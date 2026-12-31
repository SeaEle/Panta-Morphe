# SPDX-License-Identifier: GPL-3.0-or-later
"""Audit a completed four-stage distillation against matched control runs.

Reads events and PQR2 bytes only. Optional --teacher-file is streamed for
hashing, never deserialized. The report contains no filenames or input text.
"""
import argparse
import hashlib
import json
import math
from pathlib import Path
import re
import struct

from embed_model import validate

WIDTHS = (768, 384, 160, 96)


def digest(value):
    if not isinstance(value, str) or not re.fullmatch('[a-f0-9]{64}', value):
        raise ValueError('invalid SHA-256')
    return value


def events(folder):
    with (folder / 'events.jsonl').open(encoding='utf-8-sig') as stream:
        notes = [json.loads(s) for s in stream if s.strip()]
    if not notes or notes[-1].get('done') is not True or 'args' not in notes[0]:
        raise ValueError('incomplete run')
    start, last = notes[0], notes[-1]
    cfg = start['args']
    stats = [r for r in notes if 'validation' in r]
    expected = set(range(cfg['interval'], cfg['steps'], cfg['interval'])) | {cfg['steps']}
    if ({r['validation'] for r in stats} != expected
            or any(r['examples'] != r['validation'] * cfg['batch']
                   or not math.isfinite(r['loss']) for r in stats)):
        raise ValueError('inconsistent validation schedule')
    digest(cfg['base_sha'])
    digest(last['sha256'])
    return start, last, stats


def audit_student(folder, width, parent):
    start, last, stats = events(folder)
    cfg = dict(start['args'])
    mix, provided = cfg.pop('mix'), cfg.pop('teacher_sha')
    selective = cfg.pop('agree_only', False)
    if provided != parent or not (0 < mix < 1 if parent else mix == 0 and not selective):
        raise ValueError('wrong teacher or control')
    if start['width'] != width or last['width'] != width or start['initial'] != last['initial']:
        raise ValueError('wrong width or initial metrics')
    eligible = [s for s in stats if s['untouched'] >= start['initial']['untouched'] - 5]
    if not eligible or not any(
            s['validation'] == last['best_step']
            and s['loss'] == min(t['loss'] for t in eligible)
            and all(s[k] == v for k, v in last['stats'].items()) for s in eligible):
        raise ValueError('invalid development checkpoint')
    path = folder / 'romaji-v2.bin'
    if not 8 <= path.stat().st_size <= 15_000_000:
        raise ValueError('unexpected PQR2 size')
    data = path.read_bytes()
    validate(data)
    if (struct.unpack_from('<4sHH', data) != (b'PQR2', width, 9)
            or len(data) != last['bytes'] or hashlib.sha256(data).hexdigest() != last['sha256']):
        raise ValueError('wrong student export')
    record = dict(width=width, step=last['best_step'], checkpoint=digest(last['checkpoint_sha256']),
                  parent=parent, mix=mix, bytes=len(data), sha256=last['sha256'])
    if selective:
        record['agree_only'] = True
    return cfg, record, (start['initial'], start.get('gaps'))


def audit(teacher, students, controls, teacher_file=None):
    if len(students) != len(WIDTHS) or len(controls) != len(WIDTHS):
        raise ValueError('four students and controls required')
    _, end, vals = events(teacher)
    if min(r['loss'] for r in vals) != end['best_loss']:
        raise ValueError('wrong teacher development checkpoint')
    parent = end['sha256']
    if teacher_file is not None:
        with teacher_file.open('rb') as stream:
            if (teacher_file.stat().st_size != end['bytes']
                    or hashlib.file_digest(stream, 'sha256').hexdigest() != parent):
                raise ValueError('wrong teacher file')
    output = dict(teacher=parent, teacher_bytes=end['bytes'], stages=[])
    for width, kd, control in zip(WIDTHS, students, controls):
        common, student, initial = audit_student(kd, width, parent)
        other, direct, base = audit_student(control, width, None)
        if common != other or initial != base:
            raise ValueError('unmatched starting checkpoint or training schedule')
        output['stages'].append(dict(settings=common, distilled=student, control=direct))
        parent = student['checkpoint']
    return output


if __name__ == '__main__':
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('teacher', type=Path)
    cli.add_argument('--teacher-file', type=Path)
    cli.add_argument('--students', type=Path, nargs=4, required=True, metavar='DIR')
    cli.add_argument('--controls', type=Path, nargs=4, required=True, metavar='DIR')
    args = cli.parse_args()
    print(json.dumps(audit(args.teacher, args.students, args.controls, args.teacher_file), indent=2))
