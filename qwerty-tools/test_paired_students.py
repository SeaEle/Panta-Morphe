# SPDX-License-Identifier: GPL-3.0-or-later
import contextlib
import csv
import hashlib
import io
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from compare_generation import report
from paired_students import MODES, pairs


class MatchedPrograms(unittest.TestCase):
    def setUp(self):
        d = TemporaryDirectory()
        self.addCleanup(d.cleanup)
        self.root = Path(d.name)
        self.dirs = [self.root / name for name in ('before', 'direct', 'student')]
        for path in self.dirs:
            path.mkdir()
        self.save(0, [1, 1, 1, 0])
        self.save(1, [31, 1, 1, 0])
        self.save(2, [1, 31, 31, 2])

    def save(self, index, flags):
        for mode in MODES:
            data = bytes(x | (192 if mode == 'full' else 64) for x in flags)
            (self.dirs[index] / (mode + '.flags')).write_bytes(
                bytes(32) + hashlib.sha256(data).digest() + data)

    def test_same_rows_two_different_comparisons(self):
        scores, refs = pairs(*self.dirs, 4)
        rows = [('held', 'missing', 'a'), ('held', 'swap', 'a'),
                ('held', 'missing', 'b'), ('held', 'clean', 'a')]
        with contextlib.redirect_stdout(io.StringIO()):
            report(self.root, rows, scores, refs)
        with (self.root / 'comparison.csv').open(encoding='utf8') as f:
            results = {x['model']: x for x in csv.DictReader(f) if x['set'] == 'held/errors'}
        self.assertEqual('2', results['paired-lite']['gain2'])
        self.assertEqual('1', results['paired-lite']['loss2'])
        self.assertEqual('0', results['distilled-lite']['loss2'])
        self.assertEqual('current-full', results['distilled-full']['baseline'])
        self.assertEqual('control-full', results['paired-full']['baseline'])
        self.assertEqual('33.3333', results['paired-standard']['delta2_pp'])

    def test_input_mismatch_and_corrupt_cache(self):
        self.save(2, [1, 1, 0, 0])
        with self.assertRaises(ValueError):
            pairs(*self.dirs, 4)
        self.save(2, [1, 1, 1, 0])
        path = self.dirs[0] / 'standard.flags'
        path.write_bytes(path.read_bytes()[:-1] + b'x')
        with self.assertRaises(ValueError):
            pairs(*self.dirs, 4)


if __name__ == '__main__':
    unittest.main()
