# SPDX-License-Identifier: GPL-3.0-or-later
"""Targeted omission examples for the existing two-head PQR2 decoder.

The decoder writes a gap symbol before each observed key, then an edit symbol.
For a double omission we borrow an adjacent key as an anchor. The emitted text
is exactly the reference even at the start and end of the sequence.
"""
import random

import numpy as np
import torch

from train_edits import ALPHABET, BOS, EMPTY, EOS, NEAR, PAD


def missing_pair(word, first, second, slip=None):
    if not (4 <= len(word) <= 24 and 0 <= first < second < len(word)
            and all(ch in ALPHABET[:26] for ch in word)):
        raise ValueError('invalid source or missing positions')
    if slip is not None:
        i, key = slip
        if not 0 <= i < len(word) or i in (first, second) or key not in NEAR[word[i]]:
            raise ValueError('invalid additional slip')
    # Source positions are kept for the optional nearby key, never for features.
    kept = [i for i in range(len(word)) if i not in (first, second)]
    ids = [ALPHABET.index(ch) for ch in word]
    x = [BOS] + [ids[i] for i in kept] + [EOS]
    e = [-100] + x[1:-1] + [-100]
    g = [-100] + [EMPTY] * (len(x)-1)
    if slip is not None:
        x[1 + kept.index(slip[0])] = ALPHABET.index(slip[1])
    if second > first + 1:
        g[first + 1], g[second] = ids[first], ids[second]
    elif second + 1 < len(word):
        # [A B C] -> [C]. Gap(C) emits A, edit(C) emits B, next gap emits C.
        pos = first + 1
        g[pos], e[pos], g[pos + 1] = ids[first:second + 2]
    else:
        # [A B C] -> [A]. The last gap belongs to the EOS symbol.
        g[-2], e[-2], g[-1] = ids[-3:]
    return x, e, g


def example(word, rng, kind):
    if kind == 'adjacent':
        first = rng.randrange(len(word) - 1)
        return missing_pair(word, first, first + 1)
    if kind == 'apart':
        i, j = sorted(rng.sample(range(len(word) - 1), 2))
        return missing_pair(word, i, j + 1)
    if kind != 'mixed':
        raise ValueError('unrecognized example type')
    missing, changed = rng.sample(range(len(word)), 2)
    keep = [i for i in range(len(word)) if i != missing]
    ids = [ALPHABET.index(c) for c in word]
    x = [BOS] + [ids[i] for i in keep] + [EOS]
    e = [-100] + x[1:-1] + [-100]
    g = [-100] + [EMPTY] * (len(x) - 1)
    g[missing + 1] = ids[missing]
    x[1 + keep.index(changed)] = ALPHABET.index(rng.choice(NEAR[word[changed]]))
    return x, e, g


def pool(rows):
    # Balance by reading instead of oversampling entries with more spellings.
    return [v for variants in rows if (v := tuple(s for s in variants if 7 <= len(s) <= 20))]


def sample(choices, rng):
    word = rng.choice(rng.choice(choices))
    draw = rng.random()
    kind = 'adjacent' if draw < .35 else 'apart' if draw < .65 else 'mixed'
    return example(word, rng, kind)


def diagnostic(dev, device='cpu'):
    """A fixed extra development set, never scored on the test split here."""
    choices = pool(variants for _, variants in dev)
    rng = random.Random(340902)
    rows = [example(rng.choice(row), rng, kind)
            for kind in ('adjacent', 'apart', 'mixed')
            for row in rng.sample(choices, 800)]
    batches = []
    for i in range(0, len(rows), 200):
        group = rows[i:i + 200]
        width = max(len(t[0]) for t in group)
        packed = np.full((3, len(group), width), -100, np.int64)
        packed[0] = PAD
        for j, row in enumerate(group):
            packed[:, j, :len(row[0])] = row
        batches.append(torch.from_numpy(packed).to(device))
    return batches
