# SPDX-License-Identifier: GPL-3.0-or-later
from pathlib import Path
import struct
from tempfile import TemporaryDirectory
import unittest
from zipfile import ZipFile

from candidate_jar import PACKAGE, SLOTS, validate, write_jar


class CandidateChecks(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.directory = Path(temp.name)
        self.original = self.directory / 'original.jar'
        self.output = self.directory / 'candidate.jar'
        self.weight = PACKAGE + 'RomanWeights.class'
        with ZipFile(self.original, 'x') as f:
            f.writestr(self.weight, b'old')
            f.writestr('unchanged', b'protected')

    def test_correct_slot_and_shape(self):
        path = self.directory / 'network.bin'
        for slot, (_, width, size) in SLOTS.items():
            path.write_bytes(struct.pack('<4sHH', b'PQR2', width, 9) + bytes(size - 8))
            for target in SLOTS:
                if target == slot:
                    self.assertEqual(len(validate(path, target)), 64)
                else:
                    with self.assertRaises(ValueError):
                        validate(path, target)
            path.write_bytes(bytes(size))
            with self.assertRaises(ValueError):
                validate(path, slot)

    def test_binary_isolation(self):
        before = self.original.read_bytes()
        write_jar(self.original, self.output, {self.weight: b'new'})
        self.assertEqual(before, self.original.read_bytes())
        with ZipFile(self.output) as saved:
            self.assertEqual(saved.read(self.weight), b'new')
            self.assertEqual(saved.read('unchanged'), b'protected')
        with self.assertRaises(FileExistsError):
            write_jar(self.original, self.output, {self.weight: b'duplicate'})

    def test_no_other_code_changes(self):
        for change in ({}, {'unchanged': b'data'}, {PACKAGE + 'RomanLiteWeights.class': b'absent'}):
            with self.assertRaises(ValueError):
                write_jar(self.original, self.output, change)
        with ZipFile(self.original, 'a') as f:
            f.writestr(PACKAGE + 'RomanModels.class', b'incompatible review tree')
        with self.assertRaises(ValueError):
            write_jar(self.original, self.output, {self.weight: b'new'})
        self.assertFalse(self.output.exists())


if __name__ == '__main__':
    unittest.main()
