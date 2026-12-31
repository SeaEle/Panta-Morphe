# SPDX-License-Identifier: GPL-3.0-or-later
"""Locate missed correct readings in the synthetic full-mode evaluation.

Instruments temporary source copies only. Every original decision must match
a verified compare_generation.py cache byte for byte. Writes aggregate counts.
"""
import argparse
from collections import defaultdict
from concurrent.futures import ThreadPoolExecutor
import csv
import hashlib
import os
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory

import compare_generation as bench
from prepare_eval import DEFAULT_JAR, DEFAULT_WORDS, check, jdk


def patch(folder, source, edits):
    text = source.read_text(encoding='utf8')
    for old, new in edits:
        if text.count(old) != 1:
            raise ValueError('check instrumentation anchor in ' + source.name)
        text = text.replace(old, new)
    target = folder / source.name
    target.write_text(text, encoding='utf8')
    return target


def instrument(folder, jar):
    run = patch(folder, bench.HERE / 'GenerationEval.java', [
        ('private static int flags;', """private static int flags;
    static String reference, spelling;
    static int audit;

    static void match(String a,String b,String c,String d) {
        if (reference!=null && (reference.equals(a) || reference.equals(b) ||
                reference.equals(c) || reference.equals(d))) audit |= 16;
    }"""),
        ('flags = need ? 1 : 0;', """flags = need ? 1 : 0;
                    reference = target;
                    spelling = f[2];
                    audit = 0;"""),
        ('output.write(flags);', 'output.write(flags); output.write(audit);')])
    search = patch(folder, bench.BRIDGE / 'RomanSearch.java', [
        ('walk(index.root,0,0,0);', """GenerationEval.audit |= 1;
        walk(index.root,0,0,0);
        for(int i=0;i<size;i++)
            if(hits[i].word.equals(GenerationEval.reference)) GenerationEval.audit |= 8;"""),
        ('if (length<5) return;', """if (GenerationEval.spelling!=null && length==GenerationEval.spelling.length()
                && GenerationEval.spelling.equals(new String(path,0,length))) GenerationEval.audit |= 2;
        if (length<5) return;"""),
        ('hits[at]=new Hit(', """if(word.equals(GenerationEval.reference)) GenerationEval.audit |= 4;
        hits[at]=new Hit(""")])
    merged = patch(folder, bench.BRIDGE / 'QwertyCorrection.java', [
        ('this.confident = confident;', """this.confident = confident;
            GenerationEval.match(value,alternative,reserve,extra);""")])
    path = os.pathsep.join(map(str, (folder, jar)))
    subprocess.run([jdk('javac'), '-J-XX:ActiveProcessorCount=2', '--release', '11',
                    '-encoding', 'UTF-8', '-cp', path, '-d', folder, run, search, merged], check=True)
    return path


def checked_cache(cache, signature, count):
    raw = cache.read_bytes()
    if (len(raw) != 64 + count or raw[:32] != signature
            or raw[32:64] != hashlib.sha256(raw[64:]).digest()):
        raise ValueError('run compare_generation with this JAR, code and schedule first')
    return raw[64:]


def count_paths(rows, actual, original):
    if len(actual) != 2 * len(rows) or actual[::2] != original:
        raise ValueError('instrumentation changed the predictions')
    groups = defaultdict(list)
    for (group, label), flags, seen in zip(rows, original, actual[1::2]):
        if not flags & 1 or label in ('clean', 'clean-taps', 'prefix', 'compound') or label.startswith('guard-'):
            continue
        if seen & ~31 or (seen & 8 and not seen & 4) or (flags & 16 and not seen & 16):
            raise ValueError('inconsistent instrumentation')
        for key in (group + '/errors', group + '/' + label):
            groups[key].append((flags, seen))
    for key, cases in groups.items():
        missed = [seen for flags, seen in cases if not flags & 16]
        bypassed = sum(not flags & (64 | 128) for flags, _ in cases if not flags & 16)
        paths = [sum(bool(seen & bit) for seen in missed) for bit in (1, 2, 4, 8, 16)]
        found = sum(bool(seen & (4 | 16)) for seen in missed)
        yield (key, len(cases), sum(bool(f & 4) for f, _ in cases),
               sum(bool(f & 8) for f, _ in cases), len(cases) - len(missed),
               len(missed), *paths, found, len(missed) - found, bypassed)


def run(config, temp):
    selected = bench.schedules(config.inputs, config.omissions)
    check(config.dict.name, config.dict.read_bytes())
    data = b''.join(raw for _, raw in selected)
    rows = [(name, line.partition('\t')[0]) for name, raw in selected
            for line in raw.decode('utf8').splitlines()]
    lines = data.splitlines(keepends=True)
    assert len(lines) == len(rows)
    fingerprint = bench.build(temp, config.jar)
    schedule_id = bench.OMISSIONS_SHA if config.omissions else bench.HELD_SHA
    signature = hashlib.sha256(fingerprint + bytes.fromhex(schedule_id) + b'full').digest()
    expected = checked_cache(config.reference / 'full.flags', signature, len(lines))
    path = instrument(temp, config.jar)
    empty = temp / 'empty.tsv'
    empty.touch()

    def work(i):
        file = temp / f'part-{i}.tsv'
        file.write_bytes(b''.join(lines[i::config.workers]))
        return subprocess.check_output([jdk('java'), '-XX:ActiveProcessorCount=1', '-XX:+UseSerialGC',
                                        '-Xmx900m', '-cp', path, 'dev.mozkey.bridge.GenerationEval',
                                        config.dict, file, empty, 'full'])

    actual = bytearray(2 * len(lines))
    with ThreadPoolExecutor(max_workers=config.workers) as pool:
        for i, shard in enumerate(pool.map(work, range(config.workers))):
            actual[2*i::2*config.workers] = shard[::2]
            actual[2*i+1::2*config.workers] = shard[1::2]
    results = list(count_paths(rows, actual, expected))
    with config.output.open('x', encoding='utf8', newline='') as out:
        writer = csv.writer(out, lineterminator='\n')
        writer.writerow(['set', 'need', 'top1', 'top2', 'top4', 'miss4', 'walk', 'exact_spelling',
                         'inserted', 'retained', 'intermediate_match', 'seen_reading', 'not_observed',
                         'no_network'])
        writer.writerows(results)
    print('Matched all flags:', len(lines))
    for row in results:
        if row[0].endswith('/errors'):
            print(*row)


if __name__ == '__main__':
    cli = argparse.ArgumentParser(description=__doc__)
    for name in ('inputs', 'reference', 'output'):
        cli.add_argument(name, type=Path)
    cli.add_argument('--jar', type=Path, default=DEFAULT_JAR)
    cli.add_argument('--dict', type=Path, default=DEFAULT_WORDS)
    cli.add_argument('--workers', type=int, choices=range(1, 9), default=1)
    cli.add_argument('--omissions', action='store_true')
    with TemporaryDirectory() as tmp:
        run(cli.parse_args(), Path(tmp))
