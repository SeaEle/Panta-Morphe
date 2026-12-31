# SPDX-License-Identifier: GPL-3.0-or-later
"""No CUDA or training files required."""
import hashlib
import json
from pathlib import Path
import struct
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import verify_distillation as audit


class ArchiveTest(unittest.TestCase):
    def setUp(self):
        scratch = TemporaryDirectory()
        self.addCleanup(scratch.cleanup)
        self.root = Path(scratch.name)
        self.src = self.root / 'example.pt'
        self.src.write_bytes(b'not a pickle')
        parent = hashlib.sha256(self.src.read_bytes()).hexdigest()
        self.student, self.control = self.root / 'student', self.root / 'control'
        data = struct.pack('<4sHH', b'PQR2', 96, 9) + bytes(250484 - 8)
        start = dict(steps=20, interval=10, batch=2, base_sha='1' * 64, seed=123)
        stats = dict(loss=.23, untouched=995)
        validations = [dict(validation=10, examples=20, **stats),
                       dict(validation=20, examples=40, loss=.20, untouched=994)]
        self.save(self.root, [dict(args=start), *validations,
                              dict(done=True, sha256=parent, bytes=12, best_loss=.20)])
        for folder, kd in [(self.student, True), (self.control, False)]:
            folder.mkdir()
            (folder / 'romaji-v2.bin').write_bytes(data)
            cfg = dict(start, teacher_sha=parent if kd else None, mix=.32 if kd else 0)
            top = dict(args=cfg, width=96, initial=dict(untouched=1000))
            end = dict(done=True, width=96, initial=top['initial'], stats=stats, best_step=10,
                       bytes=len(data), sha256=hashlib.sha256(data).hexdigest(),
                       checkpoint_sha256='f' * 64)
            self.save(folder, [top, *validations, end])

    def save(self, folder, rows):
        (folder / 'events.jsonl').write_text(''.join(json.dumps(r) + '\n' for r in rows),
                                             encoding='utf8')

    def change(self, folder, update):
        rows = list(map(json.loads, (folder / 'events.jsonl').read_text().splitlines()))
        update(rows)
        self.save(folder, rows)

    def verify(self):
        with patch.object(audit, 'WIDTHS', (96,)):
            return audit.audit(self.root, [self.student], [self.control], self.src)

    def test_does_not_deserialize_teacher_and_uses_clean_guard(self):
        self.assertEqual(10, self.verify()['stages'][0]['distilled']['step'])
        self.src.write_bytes(b'bad contents')
        with self.assertRaisesRegex(ValueError, 'teacher file'):
            self.verify()

    def test_inconsistent_controls(self):
        self.change(self.control, lambda rows: rows[0]['args'].update(seed=987))
        with self.assertRaisesRegex(ValueError, 'unmatched'):
            self.verify()

    def test_bad_parent(self):
        self.change(self.student, lambda rows: rows[0]['args'].update(teacher_sha='e' * 64))
        with self.assertRaisesRegex(ValueError, 'wrong teacher'):
            self.verify()

    def test_reject_lower_loss_when_clean_protection_degraded(self):
        self.change(self.control, lambda rows: rows[-1].update(best_step=20,
                                                               stats=dict(loss=.20, untouched=994)))
        with self.assertRaisesRegex(ValueError, 'development checkpoint'):
            self.verify()

    def test_damaged_bytes(self):
        path = self.control / 'romaji-v2.bin'
        path.write_bytes(path.read_bytes()[:-1] + b'x')
        with self.assertRaisesRegex(ValueError, 'student export'):
            self.verify()

    def test_missing_stage(self):
        self.change(self.student, lambda rows: rows.pop(2))
        with self.assertRaisesRegex(ValueError, 'validation schedule'):
            self.verify()


if __name__ == '__main__':
    unittest.main()
