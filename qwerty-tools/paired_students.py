# SPDX-License-Identifier: GPL-3.0-or-later
"""Compare cached compare_generation runs by input within each deployment tier.

Run with a pinned dictionary split and separate reference, supervised control
and distilled results directories. No training, example output or device access.
"""
import argparse
import hashlib
from pathlib import Path

from compare_generation import heldout, report
from prepare_eval import check

MODES = ('lite', 'standard', 'full')


def decisions(folder, mode, count):
    raw = (folder / (mode + '.flags')).read_bytes()
    data = raw[64:]
    if (len(data) != count or hashlib.sha256(data).digest() != raw[32:64]
            or not any(x & 64 for x in data) or any(x & 128 for x in data) != (mode == 'full')):
        raise ValueError('invalid flags or missing inference in ' + str(folder / mode))
    return data


def pairs(reference, control, distilled, count):
    scores, references = {}, {}
    for mode in MODES:
        original, direct, student = (decisions(x, mode, count)
                                     for x in (reference, control, distilled))
        if any(((a ^ b) | (a ^ c)) & 1 for a, b, c in zip(original, direct, student)):
            raise ValueError('different correction targets across runs')
        scores['current-' + mode] = original
        scores['control-' + mode] = direct
        scores['distilled-' + mode] = student
        scores['paired-' + mode] = student
        for prefix in ('current-', 'control-', 'distilled-'):
            references[prefix + mode] = 'current-' + mode
        references['paired-' + mode] = 'control-' + mode
    return scores, references


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    for arg in ('inputs', 'current', 'control', 'distilled', 'output'):
        cli.add_argument(arg, type=Path)
    args = cli.parse_args()
    blind, test = args.inputs / 'blind-v3.tsv', args.inputs / 'test.tsv'
    for f in (blind, test):
        check(f.name, f.read_bytes())
    rows = [(name, *line.split('\t')[:2])
            for name, data in [('blind', blind.read_bytes()), ('held', heldout(test, blind))]
            for line in data.decode('utf8').splitlines()]
    scores, refs = pairs(args.current, args.control, args.distilled, len(rows))
    args.output.mkdir(parents=True, exist_ok=False)
    report(args.output, rows, scores, refs)


if __name__ == '__main__':
    main()
