# SPDX-License-Identifier: GPL-3.0-or-later
"""Offline bidirectional teacher. Never used in the Android runtime.

The frozen starting CNN predicts local errors. A Transformer adds a learned
residual using the entire current key sequence and synthetic key geometry.
Only synthetic training samples from the public reading split are accepted.
"""
import argparse
import hashlib
import json
import math
import os
from pathlib import Path
import random
import shutil
import time

import numpy as np
import torch
from torch import nn
import torch.nn.functional as F
from torch.utils.checkpoint import checkpoint

import hard_edits
import train_gpu as cnn
from train_edits import (ALPHABET, PAD, ROWS, SEED, dataset, evaluate, loss,
                         noisy, split)


WORDS_SHA = '23d120a0c640041a8ae2d7d66425bb96037c4a74a38f6b7b922eff41d3adcb9f'


def check(path, expected):
    with path.open('rb') as file:
        digest = hashlib.file_digest(file, 'sha256').hexdigest()
    if digest != expected:
        raise ValueError('unexpected SHA-256 for ' + path.name)
    return digest


def load_cnn(path, digest):
    check(path, digest)
    state = torch.load(path, map_location='cpu', weights_only=True)
    model = cnn.Residual(state['width'])
    model.load_state_dict(state['net'])
    return model


def key_features():
    coords = torch.zeros(39, 8)
    for y, (offset, row) in enumerate(zip((0., 0., .25, .75), ('1234567890', *ROWS))):
        for x, ch in enumerate(row):
            i = ALPHABET.index(ch)
            coords[i, 0] = (x + offset - 4.5) / 5.
            coords[i, 1] = y / 3.
            coords[i, y + 2] = 1.
    coords[36, 6] = coords[37, 7] = 1.
    return coords


class Block(nn.Module):
    def __init__(self, width):
        super().__init__()
        self.heads = width // 64
        self.attn_norm = nn.LayerNorm(width)
        self.qkv = nn.Linear(width, 3 * width, bias=False)
        self.out = nn.Linear(width, width, bias=False)
        self.ff_norm = nn.LayerNorm(width)
        self.up = nn.Linear(width, 4 * width, bias=False)
        self.down = nn.Linear(4 * width, width, bias=False)

    def forward(self, h, valid):
        b, n, d = h.shape
        qkv = self.qkv(self.attn_norm(h)).view(b, n, 3, self.heads, 64)
        q, k, v = qkv.permute(2, 0, 3, 1, 4).unbind()
        z = F.scaled_dot_product_attention(q, k, v, attn_mask=valid[:, None, None, :])
        h = h + self.out(z.transpose(1, 2).reshape(b, n, d))
        return h + self.down(F.gelu(self.up(self.ff_norm(h)), approximate='tanh'))


class Teacher(nn.Module):
    def __init__(self, base, width=1536, depth=18):
        super().__init__()
        self.base = base.eval().requires_grad_(False)
        self.register_buffer('coords', key_features())
        self.width, self.depth = width, depth
        self.early = nn.LayerNorm(base.width)
        self.late = nn.LayerNorm(base.width)
        self.features = nn.Linear(2 * base.width + 54 + 8, width)
        self.symbol = nn.Embedding(39, width, padding_idx=PAD)
        self.position = nn.Parameter(torch.randn(1, 34, width) * .10)
        self.blocks = nn.ModuleList(Block(width) for _ in range(depth))
        self.norm = nn.LayerNorm(width)
        self.output = nn.Linear(width, 54)
        nn.init.zeros_(self.output.weight)
        nn.init.zeros_(self.output.bias)
        self.recompute = True

    def train(self, mode=True):
        super().train(mode)
        self.base.eval()
        return self

    @torch.no_grad()
    def source(self, keys, valid):
        h = self.base.embed(keys).transpose(1, 2)
        for i, (layer, norm) in enumerate(zip(self.base.layers, self.base.norm)):
            z = norm(layer(h))
            if i > 0 and i % 2 == 0:
                z = z + skip
            h = F.relu(z) * valid[:, None, :]
            if i == 0:
                early = h
            if i % 2 == 0:
                skip = h
        return early.transpose(1, 2), h.transpose(1, 2), self.base.readout(h).transpose(1, 2)

    def forward(self, keys):
        valid = keys != PAD
        first, last, base = self.source(keys, valid)
        info = torch.cat([self.early(first.float()), self.late(last.float()),
                          base.float() / 6., self.coords[keys]], dim=-1)
        h = self.features(info) + self.symbol(keys) + self.position[:, :keys.size(1)]
        for layer in self.blocks:
            h = checkpoint(layer, h, valid, use_reentrant=False) if (
                self.training and self.recompute) else layer(h, valid)
        return base.float() + self.output(self.norm(h)).float()


def atomic_save(obj, path):
    tmp = path.with_suffix('.part')
    torch.save(obj, tmp)
    tmp.replace(path)


def report(folder, **metrics):
    text = json.dumps(metrics, allow_nan=False)
    print(text, flush=True)
    with (folder / 'events.jsonl').open('a', encoding='ascii') as f:
        f.write(text + '\n')


def batches(seed, batch, count=4):
    """Sort a small block by effective length to avoid training on padding."""
    data = cnn.make_batch((seed, batch * count))
    lengths = (data[0] != PAD).sum(axis=1)
    order = np.argsort(lengths)
    groups = [order[i * batch:(i + 1) * batch] for i in range(count)]
    random.Random(seed).shuffle(groups)
    for g in groups:
        limit = min(32, int((lengths[g].max() + 3) // 4) * 4)
        yield np.ascontiguousarray(data[:, g, :limit])


def initialize(args):
    import psutil
    ps = psutil.Process()
    avail = ps.cpu_affinity()
    if len(avail) < 5:
        raise RuntimeError('insufficient spare CPU threads')
    ps.cpu_affinity(avail[:min(4, len(avail) - 2)])
    torch.set_num_threads(2)
    torch.set_num_interop_threads(1)
    torch.manual_seed(args.seed)
    torch.backends.cuda.matmul.allow_tf32 = True
    torch.backends.cudnn.allow_tf32 = True
    if not torch.cuda.is_available() or not torch.cuda.is_bf16_supported():
        raise RuntimeError('requires a BF16 CUDA device')
    mem, total = torch.cuda.mem_get_info()
    cap = min(mem - 1850 * 1024**2, 12500 * 1024**2)
    if cap < 10300 * 1024**2:
        raise RuntimeError(f'not enough free GPU memory: {mem}')
    torch.cuda.set_per_process_memory_fraction(cap / total)
    check(args.words, WORDS_SHA)
    train, dev, _ = split(args.words)
    neg = hard_edits.confusables([variants for _, variants in train])
    cnn.prepare(args.words, neg, args.swaps)
    val = [t.cuda() for t in dataset(dev, 6000, random.Random(SEED+100))]
    if len(train) != 139704 or len(dev) != 7803:
        raise ValueError('dictionary split mismatch')
    return val


def validate(net, val):
    net.eval()
    # Autocast and inference have separate lifetimes from optimizer updates.
    with torch.no_grad(), torch.autocast('cuda', dtype=torch.bfloat16, enabled=isinstance(net, Teacher)):
        return evaluate(net, val)


def train(args):
    if args.steps < 1 or args.batch < 1 or args.interval < 1 or not 0 <= args.swaps <= 1:
        raise ValueError('invalid schedule')
    args.output.mkdir(parents=True, exist_ok=args.resume)
    args.work.mkdir(parents=True, exist_ok=args.resume)
    if shutil.disk_usage(args.work).free < 22 * 1024**3:
        raise RuntimeError('insufficient space for atomic checkpoints')
    val = initialize(args)
    net = Teacher(load_cnn(args.base, args.base_sha)).cuda()
    net.recompute = not args.no_recompute
    settings = {k: v for k, v in vars(args).items() if k not in
                ('output','work','resume','words','base','no_recompute')}
    parameters = [p for p in net.parameters() if p.requires_grad]
    optimizer = torch.optim.AdamW(parameters, lr=args.lr, weight_decay=.04,
                                  betas=(.9, .98), fused=True)
    best, start, initial = float('inf'), 0, None
    if args.resume:
        ck = torch.load(args.work / 'last.pt', weights_only=True, map_location='cpu')
        if ck['args'] != settings:
            raise ValueError('training configuration changed')
        net.load_state_dict(ck['model'])
        optimizer.load_state_dict(ck['optimizer'])
        best, start, initial = ck['best'], ck['step'], ck['initial']
        del ck
    else:
        reference = validate(net.base, val)
        initial = validate(net, val)
        with torch.no_grad(), torch.autocast('cuda', dtype=torch.bfloat16):
            keys = val[0][0][:12]
            torch.testing.assert_close(net(keys), net.base(keys).float(), rtol=0., atol=1e-4)
        report(args.output, args=settings, reference=reference, initial=initial,
               params=sum(p.numel() for p in net.parameters()),
               trainable=sum(p.numel() for p in parameters),
               device=torch.cuda.get_device_name(), torch=str(torch.__version__))
    begin = time.monotonic()
    iterator = None
    for step in range(start, args.steps):
        if iterator is None or step % 4 == 0:
            iterator = batches(args.seed + step // 4, args.batch)
            for _ in range(step % 4):
                next(iterator)
        x, e, g = torch.from_numpy(next(iterator)).cuda().long()
        net.train()
        optimizer.zero_grad(set_to_none=True)
        lr = args.lr * min(1., (step+1)/max(1, args.steps*.05)) * (
            .08+.92*.5*(1+math.cos(math.pi*step/args.steps)))
        optimizer.param_groups[0]['lr'] = lr
        with torch.autocast('cuda', dtype=torch.bfloat16):
            y = net(x)
            objective = loss(y, x, e, g)
        objective.backward()
        grad = torch.nn.utils.clip_grad_norm_(parameters, 1., error_if_nonfinite=True)
        optimizer.step()
        current = step+1
        if current in (1, 10, 50) or current % 100 == 0:
            report(args.output, step=current, seconds=round(time.monotonic()-begin, 2),
                   lr=lr, train_loss=objective.item(), grad=grad.item(),
                   peak=torch.cuda.max_memory_allocated())
        if current % args.interval and current != args.steps:
            continue
        optimizer.zero_grad(set_to_none=True)
        stats = validate(net, val)
        if not math.isfinite(stats['loss']):
            raise RuntimeError('non-finite development loss')
        if stats['loss'] < best:
            best = stats['loss']
            # Persist trainable weights in BF16, preserve frozen CNN and LayerNorm
            # state in float32. The checkpoint is used only by offline distillation.
            saved = {k: v.detach().cpu().to(torch.bfloat16 if v.ndim >= 2 and
                     not k.startswith('base.') else v.dtype) for k, v in net.state_dict().items()}
            atomic_save(dict(weights=saved, step=current, args=settings,
                             width=net.width, depth=net.depth, metrics=stats),
                        args.work / 'best.pt')
            del saved
        report(args.output, validation=current, examples=current*args.batch,
               best=best, elapsed=round(time.monotonic()-begin, 1), **stats)
        if current % (args.interval * 4) == 0 or current == args.steps or current == args.interval:
            atomic_save(dict(model=net.state_dict(), optimizer=optimizer.state_dict(), args=settings,
                             step=current, initial=initial, best=best), args.work / 'last.pt')
    path = args.work / 'best.pt'
    with path.open('rb') as f:
        digest = hashlib.file_digest(f, 'sha256').hexdigest()
    report(args.output, done=True, best_loss=best, sha256=digest, bytes=path.stat().st_size)


if __name__ == '__main__':
    cli = argparse.ArgumentParser(description=__doc__)
    for key in ('words', 'base', 'work', 'output'):
        cli.add_argument('--'+key, type=Path, required=True)
    cli.add_argument('--base-sha', required=True)
    cli.add_argument('--batch', type=int, default=128)
    cli.add_argument('--seed', type=int, default=331719)
    cli.add_argument('--steps', type=int, default=12000)
    cli.add_argument('--interval', type=int, default=500)
    cli.add_argument('--lr', type=float, default=.000035)
    cli.add_argument('--swaps', type=float, default=.05)
    cli.add_argument('--resume', action='store_true')
    cli.add_argument('--no-recompute', action='store_true')
    train(cli.parse_args())
