# SPDX-License-Identifier: GPL-3.0-or-later
"""Prepare the frozen evaluation for the QWERTY-only review tree.

The review tree has no dialect module and stores data separately from model
loaders. Adapt just those four references in the *test* drivers, leaving every
production class, target, score, threshold and aggregation rule untouched.
"""
import argparse
import hashlib
from pathlib import Path
import shutil

HERE = Path(__file__).resolve().parent
BRIDGE = Path('extensions/panta-extension/src/main/java/dev/mozkey/bridge')
TESTS = ('prepare_eval.py', 'TrainingWords.java', 'freeze_eval.py', 'regions.txt',
         'compare_generation.py', 'GenerationEval.java', 'JapaneseBenchmark.java',
         'AdaptiveBenchmark.java', 'devicebench/bench.py', 'devicebench/ModelProbe.java')


def compatible(source):
    for old, new in (
        ('RegionalJapanese.ALL, hints', 'hints'),
        ('RomanLiteWeights.NETWORK', 'RomanModels.Ultra.NETWORK'),
        ('RomanLargeWeights.NETWORK', 'RomanModels.Full.NETWORK'),
        ('RomanWeights.NETWORK', 'RomanModels.Standard.NETWORK'),
    ):
        if source.count(old) != 1:
            raise ValueError('check harness compatibility at ' + old)
        source = source.replace(old, new)
    return source


def prepare(review, dest):
    jar = review / 'qwerty-tools/build/libs/panta-mozkey.jar'
    source = review / BRIDGE / 'RomanNet.java'
    if not jar.is_file() or not source.is_file() or not (source.parent / 'RomanModels.java').exists():
        raise ValueError('use a built QWERTY-only worktree')
    dest.mkdir(parents=True, exist_ok=False)
    (dest / BRIDGE).mkdir(parents=True)
    shutil.copyfile(source, dest / BRIDGE / source.name)
    shutil.copyfile(jar, dest / 'core.jar')
    for name in TESTS:
        src = HERE / name
        folder = dest / ('bench' if '/' in name else 'qwerty-tools')
        folder.mkdir(exist_ok=True)
        out = folder / src.name
        if src.name in ('GenerationEval.java', 'ModelProbe.java'):
            out.write_text(compatible(src.read_text(encoding='utf8')), encoding='utf8', newline='\n')
        else:
            shutil.copyfile(src, out)
    entries = [hashlib.sha256(p.read_bytes()).hexdigest() + '  ' + p.relative_to(dest).as_posix()
               for p in sorted(dest.rglob('*')) if p.is_file()]
    (dest / 'checksums.sha256').write_text('\n'.join(entries) + '\n', encoding='ascii', newline='\n')


if __name__ == '__main__':
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('review', type=Path)
    cli.add_argument('output', type=Path)
    args = cli.parse_args()
    prepare(args.review, args.output)
