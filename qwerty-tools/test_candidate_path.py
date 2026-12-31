# SPDX-License-Identifier: GPL-3.0-or-later
"""Exercise aggregate accounting without requiring a dictionary or JDK."""
import hashlib
from pathlib import Path
import tempfile
import unittest

import candidate_path


class CandidatePathTest(unittest.TestCase):
    def test_missing_reading_is_counted_once_across_paths(self):
        # Rows include a top-1 hit, four misses and two controls. Reaching
        # the exact spelling without an inserted word does not prove a hit.
        pairs = [(31, 16), (65, 1 | 2), (1, 1 | 4 | 8 | 16),
                 (3, 16), (1, 1 | 4), (0, 1), (1, 2)]
        rows = [('blind', 'two-missing')] * 6 + [('blind', 'clean-taps')]
        expected = bytes(a for a, _ in pairs)
        observed = bytes(item for pair in pairs for item in pair)
        result = list(candidate_path.count_paths(rows, observed, expected))
        self.assertEqual(('blind/errors', 5, 1, 1, 1, 4, 3, 1, 2, 1, 2, 3, 1, 3), result[0])
        self.assertEqual('blind/two-missing', result[1][0])
        self.assertEqual(result[0][1:], result[1][1:])

    def test_reject_changed_predictions_and_stale_cache(self):
        with self.assertRaisesRegex(ValueError, 'changed'):
            list(candidate_path.count_paths([('a', 'b')], b'\x01\x00', b'\x03'))
        with self.assertRaisesRegex(ValueError, 'inconsistent'):
            list(candidate_path.count_paths([('a', 'b')], b'\x01\x08', b'\x01'))
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / 'full.flags'
            raw = b'\1\3'
            signature = bytes(32)
            path.write_bytes(signature + hashlib.sha256(raw).digest() + raw)
            self.assertEqual(raw, candidate_path.checked_cache(path, signature, 2))
            with self.assertRaises(ValueError):
                candidate_path.checked_cache(path, b'0' * 32, 2)
            path.write_bytes(path.read_bytes()[:-1] + b'x')
            with self.assertRaises(ValueError):
                candidate_path.checked_cache(path, signature, 2)


if __name__ == '__main__':
    unittest.main()
