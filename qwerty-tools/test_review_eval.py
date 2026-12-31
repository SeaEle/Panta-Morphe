# SPDX-License-Identifier: GPL-3.0-or-later
import tempfile
import unittest
from pathlib import Path

from review_eval import BRIDGE, HERE, compatible, prepare


class ReviewInputs(unittest.TestCase):
    def test_reject_missing_or_repeated_reference(self):
        text = (HERE / 'GenerationEval.java').read_text(encoding='utf8')
        with self.assertRaises(ValueError):
            compatible(text.replace('RegionalJapanese.ALL, hints', 'hints'))
        with self.assertRaises(ValueError):
            compatible(text + ' RomanWeights.NETWORK')

    def test_only_test_drivers_change(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            review = root / 'checkout'
            dest = root / 'run'
            (review / BRIDGE).mkdir(parents=True)
            (review / BRIDGE / 'RomanNet.java').write_bytes(b'fixture\n')
            (review / BRIDGE / 'RomanModels.java').touch()
            jar = review / 'qwerty-tools/build/libs/panta-mozkey.jar'
            jar.parent.mkdir(parents=True)
            jar.write_bytes(b'jar')
            prepare(review, dest)
            self.assertEqual(b'jar', (dest / 'core.jar').read_bytes())
            self.assertEqual(b'fixture\n', (dest / BRIDGE / 'RomanNet.java').read_bytes())
            for path in ('qwerty-tools/GenerationEval.java', 'bench/ModelProbe.java'):
                text = (dest / path).read_text(encoding='utf8')
                self.assertNotIn('RegionalJapanese.ALL', text)
                for slot in ('Ultra', 'Standard', 'Full'):
                    self.assertIn('RomanModels.' + slot + '.NETWORK', text)
            for path in ('regions.txt', 'compare_generation.py', 'freeze_eval.py'):
                self.assertEqual((HERE / path).read_bytes(), (dest / 'qwerty-tools' / path).read_bytes())
            with self.assertRaises(FileExistsError):
                prepare(review, dest)


if __name__ == '__main__':
    unittest.main()
