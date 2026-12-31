# SPDX-License-Identifier: GPL-3.0-or-later
"""Offline staged distillation of a synthetic Japanese typing teacher.

One command runs a single link so that the next link can verify its parent.
Run a matched supervision-only control by omitting --teacher and setting
--mix 0. Neither the held-out schedule nor installed IME data are inputs.
"""
import argparse
import hashlib
import math
from pathlib import Path
import random
import shutil
import time

import torch
from torch.nn import functional as F

import gap_examples
import hard_edits
import train_gpu as cnn
from train_edits import EMPTY, SEED, dataset, evaluate, loss, split
from train_teacher import (Teacher, WORDS_SHA, atomic_save, check, load_cnn,
                           report, validate)


def sha(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def teacher_from(path, digest):
    check(path, digest)
    state = torch.load(path, map_location='cpu', weights_only=True)
    if 'weights' in state:
        weights = state['weights']
        guide = Teacher(cnn.Residual(weights['base.layers.0.weight'].size(0)),
                        width=state['width'], depth=state['depth'])
    else:
        weights = state['net']
        guide = cnn.Residual(state['width'])
    guide.load_state_dict(weights)
    return guide.eval().requires_grad_(False)


def agreement(answer, x, e, g):
    """Apply the same copy and empty priors as the development decoder."""
    scores = answer.detach().float().clone()
    scores[:, :, 27 + EMPTY] -= math.log(.40)
    scores.scatter_add_(2, x.clamp(max=25).unsqueeze(2),
                        ((x < 26) * -math.log(.55)).unsqueeze(2))
    return scores.view(*x.shape, 2, 27).argmax(-1) == torch.stack((e, g), -1)


def selective_loss(logits, answer, x, e, g, mix, temp):
    # Every labeled symbol receives supervision. Only soften a head for
    # which the calibrated teacher already predicts the reference symbol.
    z = logits.float().reshape(*x.shape, 2, 27)
    t = answer.detach().float().reshape_as(z)
    target = torch.stack((e, g), -1)
    direct = F.cross_entropy(z.flatten(0, 2), target.flatten(), reduction='none')
    weights = torch.stack((torch.where(x == e, .55, 1.), torch.where(g == EMPTY, .40, 1.)), -1)
    direct = direct.view_as(target) * weights
    soft = F.kl_div(F.log_softmax(z / temp, -1), F.softmax(t / temp, -1),
                    reduction='none').sum(-1) * temp ** 2
    alpha = agreement(answer, x, e, g) * mix
    return ((1 - alpha) * direct + alpha * soft).sum() / (g != -100).sum()


def objective(logits, answer, x, e, g, mix, temp, agree_only=False):
    # FP32 soft labels, independent masks for the replacement and gap heads.
    # Keep ground truth on every example, including hard negatives.
    if agree_only and mix:
        return selective_loss(logits, answer, x, e, g, mix, temp)
    direct = loss(logits, x, e, g)
    if mix == 0:
        return direct
    soft = hard_edits.soft_loss(logits.float(), answer.detach().float(), e, g, temp)
    return (1 - mix) * direct + mix * soft


def configure(args):
    import psutil
    owner = psutil.Process()
    cpus = owner.cpu_affinity()
    if len(cpus) < 4:
        raise RuntimeError('not enough CPU threads')
    owner.cpu_affinity(cpus[:min(4, len(cpus) - 2)])
    torch.set_num_threads(2)
    torch.set_num_interop_threads(1)
    torch.manual_seed(args.seed)
    if not torch.cuda.is_available() or not torch.cuda.is_bf16_supported():
        raise RuntimeError('CUDA BF16 unavailable')
    free, total = torch.cuda.mem_get_info()
    cap = min(free - 1850 * 1024**2, 11000 * 1024**2)
    if cap < 5500 * 1024**2:
        raise RuntimeError('insufficient memory for a student run')
    torch.cuda.set_per_process_memory_fraction(cap / total)
    torch.backends.cuda.matmul.allow_tf32 = True
    torch.backends.cudnn.allow_tf32 = True
    check(args.words, WORDS_SHA)
    train, dev, test = split(args.words)
    if [len(train), len(dev), len(test)] != [139704, 7803, 7719]:
        raise ValueError('unexpected split')
    pairs = hard_edits.confusables([variants for _, variants in train])
    cnn.prepare(args.words, pairs, args.swaps, args.gap_rate)
    val = [t.cuda() for t in dataset(dev, 6000, random.Random(SEED + 100))]
    return val, gap_examples.diagnostic(dev, 'cuda') if args.gap_rate else None


def eligible(stats, first, tolerance=5):
    # Development data only. An extra 0.5% clean-input damage disqualifies
    # the candidate irrespective of the loss on synthetic typos.
    return stats['untouched'] >= first['untouched'] - tolerance


def config(args):
    if (not 0 <= args.mix < 1 or not 0 <= args.swaps <= 1 or not 0 < args.lr <= .01
            or not 0 <= args.gap_rate <= .3
            or not .5 <= args.temperature <= 5 or min(args.batch, args.steps, args.interval) < 1
            or getattr(args, "agree_only", False) and not args.mix
            or bool(args.mix) != bool(args.teacher)
            or bool(args.teacher) != bool(args.teacher_sha)):
        raise ValueError('invalid schedule or inconsistent teacher arguments')
    return {k: v for k, v in vars(args).items() if k not in
            ('output', 'work', 'resume', 'words', 'base', 'teacher')
            and (k not in ('gap_rate', 'agree_only') or v)}


def train(args):
    settings = config(args)
    args.work.mkdir(parents=True, exist_ok=args.resume)
    args.output.mkdir(parents=True, exist_ok=args.resume)
    if shutil.disk_usage(args.work).free < 2 * 1024**3:
        raise RuntimeError('insufficient space for checkpoints')
    val, gaps = configure(args)
    net = load_cnn(args.base, args.base_sha).cuda()
    if net.width not in (96, 160, 384, 768):
        raise ValueError('unsupported export width')
    guide = teacher_from(args.teacher, args.teacher_sha).cuda() if args.mix else None
    if guide is not None and guide.width <= net.width:
        raise ValueError('the guide should be wider than the student')
    opt = torch.optim.AdamW(net.parameters(), lr=args.lr, weight_decay=.012, fused=True)
    best, start = float('inf'), 0
    if args.resume:
        ck = torch.load(args.work / 'last.pt', map_location='cpu', weights_only=True)
        if ck['args'] != settings:
            raise ValueError('training configuration changed')
        net.load_state_dict(ck['net'])
        opt.load_state_dict(ck['optimizer'])
        best, start, initial = ck['best'], ck['step'], ck['initial']
        del ck
    else:
        initial = evaluate(net, val)
        report(args.output, args=settings, width=net.width, initial=initial,
               gaps=evaluate(net, gaps) if gaps else None,
               guide=validate(guide, val) if guide is not None else None,
               torch=str(torch.__version__), trainable=sum(p.numel() for p in net.parameters()))
    begin = time.monotonic()
    for step in range(start, args.steps):
        # Unsorted batches keep running means comparable to the warm start.
        # The control uses exactly the same samples and learning-rate schedule.
        x, e, g = torch.from_numpy(cnn.make_batch((args.seed + step, args.batch))).cuda().long()
        net.train()
        lr = args.lr * min(1., .1 + step / max(1, .04 * args.steps)) * (
            .08 + .92 * .5 * (1 + math.cos(math.pi * step / args.steps)))
        opt.param_groups[0]['lr'] = lr
        opt.zero_grad(set_to_none=True)
        answer = None
        if guide is not None:
            with torch.no_grad(), torch.autocast('cuda', dtype=torch.bfloat16,
                                                 enabled=isinstance(guide, Teacher)):
                answer = guide(x)
        mix = args.mix * min(1., .5 + 2. * (1. - step / args.steps))
        obj = objective(net(x), answer, x, e, g, mix, args.temperature, args.agree_only)
        obj.backward()
        torch.nn.utils.clip_grad_norm_(net.parameters(), 2., error_if_nonfinite=True)
        opt.step()
        step += 1
        if step in (1, 10, 100) or step % 250 == 0:
            report(args.output, step=step, lr=lr, train_loss=obj.item(), mix=mix,
                   seconds=round(time.monotonic() - begin, 2), peak=torch.cuda.max_memory_allocated())
        if step % args.interval and step != args.steps:
            continue
        # The extra validation set is diagnostic only. Use the same objective
        # and clean-input guard for every arm, even with --gap-rate.
        stats = evaluate(net, val)
        extra = evaluate(net, gaps) if gaps else None
        if not math.isfinite(stats['loss']):
            raise RuntimeError('non-finite development loss')
        if stats['loss'] < best and eligible(stats, initial):
            best = stats['loss']
            atomic_save(dict(net=net.state_dict(), width=net.width, step=step, args=settings,
                             metrics=stats, gaps=extra), args.work / 'best.pt')
        report(args.output, validation=step, examples=step * args.batch, gaps=extra,
               best=best if math.isfinite(best) else None, **stats)
        if step == args.interval or step % (args.interval * 4) == 0 or step == args.steps:
            atomic_save(dict(net=net.state_dict(), optimizer=opt.state_dict(), step=step,
                             initial=initial, best=best, args=settings), args.work / 'last.pt')
    if not math.isfinite(best):
        raise RuntimeError('no candidate passed the clean-input development guard')
    path = args.work / 'best.pt'
    best_state = torch.load(path, map_location='cpu', weights_only=True)
    if best_state['args'] != settings or best_state['metrics']['loss'] != best:
        raise ValueError('best checkpoint does not match this run')
    net.load_state_dict(best_state['net'])
    net.eval()
    model = cnn.encode(net)
    target = args.output / 'romaji-v2.bin'
    cnn.atomic(target, model)
    report(args.output, done=True, width=net.width, best_step=best_state['step'],
           stats=best_state['metrics'], gaps=best_state.get('gaps'), initial=initial, sha256=sha(target), bytes=len(model),
           checkpoint_sha256=sha(path), seconds=round(time.monotonic() - begin, 2))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for item in ('words', 'base', 'work', 'output'):
        parser.add_argument('--' + item, type=Path, required=True)
    parser.add_argument('--base-sha', required=True)
    parser.add_argument('--teacher', type=Path)
    parser.add_argument('--teacher-sha')
    parser.add_argument('--steps', type=int, default=6000)
    parser.add_argument('--interval', type=int, default=500)
    parser.add_argument('--batch', type=int, default=192)
    parser.add_argument('--lr', type=float, default=.00007)
    parser.add_argument('--seed', type=int, default=3396000)
    parser.add_argument('--swaps', type=float, default=.055)
    parser.add_argument('--gap-rate', type=float, default=0.,
                        help='fraction of targeted omission examples (0 to .30)')
    parser.add_argument('--mix', type=float, default=.32)
    parser.add_argument('--agree-only', action='store_true',
                        help='soften only heads where the teacher predicts the reference label')
    parser.add_argument('--temperature', type=float, default=1.7)
    parser.add_argument('--resume', action='store_true')
    train(parser.parse_args())
