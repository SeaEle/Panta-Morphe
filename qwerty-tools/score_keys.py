# SPDX-License-Identifier: GPL-3.0-or-later
"""Measure exact restored key sequences with no dictionary, beam or IME ranking.

Read only quantized PQR files and the fixed synthetic schedule. This is an
ablation of the model, not a substitute for the Java candidate evaluation.
"""
import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path
import struct

import numpy as np
import torch
from torch.nn import functional as F

from embed_model import validate

ALPHABET = 'abcdefghijklmnopqrstuvwxyz1234567890'
SYMBOL = [*ALPHABET[:26], '']
SCHEDULE = '89a16b18762db0388e5f5dcf88721cd358506dd33babba3e30dca1b1415706ce'


def unpack(data, device):
    validate(data)
    lite = data[:4] == b'PQR1'
    width, depth = (56, 4) if lite else struct.unpack_from('<HH', data, 4)
    channels = 20 if lite else 32
    pos = 4 if lite else 8

    def array(dtype, size):
        nonlocal pos
        result = np.frombuffer(data, dtype=dtype, count=size, offset=pos)
        pos += result.nbytes
        return torch.from_numpy(result.copy()).to(device)

    def matrix(rows, cols):
        scale = array('<f4', rows)
        return array('i1', rows * cols).reshape(rows, cols) * scale[:, None]

    embed = matrix(39, channels)
    layers = []
    for i in range(depth + 1):
        kernel = 5 if i == 0 else 1 if i == depth else 3
        out = 54 if i == depth else width
        weight = matrix(out, channels * kernel).reshape(out, kernel, channels)
        layers.append((weight.transpose(1, 2).contiguous(), array('<f4', out)))
        channels = out
    if pos != len(data):
        raise ValueError('unexpected payload length')
    return lite, embed, layers


def infer(net, x):
    lite, embed, layers = net
    mask = (x != 38).unsqueeze(1)
    h = F.embedding(x, embed).transpose(1, 2) * mask
    skip = None
    for i, (w, bias) in enumerate(layers):
        z = F.conv1d(h, w, bias, padding=w.size(2) // 2)
        if i == len(layers) - 1:
            break
        if lite:
            h = (F.relu(z) + h if i % 2 else F.relu(z)) * mask
        else:
            h = F.relu(z + skip if i and i % 2 == 0 else z) * mask
            if i % 2 == 0:
                skip = h
    return corrected_scores(z.transpose(1, 2).contiguous(), x)


def corrected_scores(scores, x):
    # Undo the two clean-label loss weights before greedy decoding.
    scores[:, :, 53] += .91629073
    scores.scatter_add_(2, x.clamp(max=25).unsqueeze(2), (x < 26).float().unsqueeze(2) * .597837)
    return scores


def greedy(net, keys, device, inference=infer):
    # Both heads emit 26 letters or the empty symbol. Only EOS's gap is used.
    size = max(map(len, keys)) + 2
    rows = [[36, *(ALPHABET.index(c) for c in s), 37] + [38] * (size - 2 - len(s)) for s in keys]
    x = torch.tensor(rows, device=device)
    y = inference(net, x).view(len(keys), size, 2, 27).argmax(-1).tolist()
    for row, typed in zip(y, keys):
        yield ''.join(SYMBOL[g] + SYMBOL[e] for e, g in row[1:len(typed)+1]) + SYMBOL[row[len(typed)+1][1]]


def frozen_cases(schedule):
    data = schedule.read_bytes()
    if hashlib.sha256(data).hexdigest() != SCHEDULE:
        raise ValueError('unexpected evaluation input')
    cases = [line.split('\t') for line in data.decode().splitlines()]
    # Keep all 16,200 corruptions including those with an equivalent kana spelling.
    # Clean words and prefixes require literal preservation. Compound cases are
    # omitted because some sequences exceed the maximum model length.
    return [row for row in cases if row[0] != 'compound']


@torch.inference_mode()
def measure(net, cases, device, inference=infer):
    total, hit = Counter(), Counter()
    for i in range(0, len(cases), 256):
        batch = cases[i:i+256]
        outputs = greedy(net, [row[3] for row in batch], device, inference)
        for (kind, _, target, keys), pred in zip(batch, outputs):
            if kind == 'clean':
                continue  # duplicated by clean-taps
            if kind in ('clean-taps', 'prefix'):
                target = keys
            else:
                total['errors'] += 1
                hit['errors'] += int(pred == target)
            total[kind] += 1
            hit[kind] += int(pred == target)
    return total, hit


@torch.inference_mode()
def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('schedule', type=Path)
    parser.add_argument('models', type=Path, nargs='+')
    parser.add_argument('--device', choices=('cpu', 'cuda'), default='cpu')
    args = parser.parse_args()
    torch.set_num_threads(2)
    torch.set_num_interop_threads(1)
    torch.backends.cudnn.allow_tf32 = False
    cases = frozen_cases(args.schedule)
    for path in args.models:
        binary = path.read_bytes()
        net = unpack(binary, args.device)
        total, hit = measure(net, cases, args.device)
        print(json.dumps({'sha256': hashlib.sha256(binary).hexdigest(), 'bytes': len(binary),
                          'hit': hit, 'total': total}), flush=True)


if __name__ == '__main__':
    main()
