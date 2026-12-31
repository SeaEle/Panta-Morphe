# SPDX-License-Identifier: GPL-3.0-or-later
"""Round-trip labels, corrupted input isolation and repeatable schedules."""
from argparse import Namespace
from itertools import combinations
import random
from unittest import TestCase, main
from unittest.mock import patch

import distill_stages as stages
import gap_examples as gaps
import numpy as np
import train_gpu as cnn
from train_edits import ALPHABET, BOS, EMPTY, EOS, NEAR


class GapTest(TestCase):
    def decode(self, sample, reference):
        x, e, g = sample
        self.assertEqual((x[0], x[-1]), (BOS, EOS))
        self.assertEqual((e[0], e[-1], g[0]), (-100, -100, -100))
        self.assertEqual(len(g), len(x))
        self.assertEqual(len(e), len(x))
        emitted = ''.join(ALPHABET[z] for pair in zip(g[1:], e[1:])
                          for z in pair if z not in (EMPTY, -100))
        self.assertEqual(reference, emitted)
        return ''.join(ALPHABET[z] for z in x[1:-1])

    def test_every_pair_with_starts_ends_and_repeated_letters(self):
        for word in ('kore', 'aaaaaa', 'konnichiwa', 'yukkuri', ALPHABET[:24]):
            for i, j in combinations(range(len(word)), 2):
                sample = gaps.missing_pair(word, i, j)
                self.assertEqual(word[:i] + word[i+1:j] + word[j+1:],
                                 self.decode(sample, word))
                k = next(n for n in range(len(word)) if n != i and n != j)
                wrong = NEAR[word[k]][0]
                slipped = gaps.missing_pair(word, i, j, (k, wrong))
                self.assertEqual(sample[1:], slipped[1:])
                self.assertEqual(''.join(wrong if n == k else ch
                                         for n, ch in enumerate(word) if n not in (i, j)),
                                 self.decode(slipped, word))

    def test_only_valid_omissions(self):
        for w, i, j in [('xxx', 0, 2), ('a2ei', 1, 2), ('abcd', -1, 0),
                        ('abcd', 0, 4), ('abcd', 2, 2), ('abcd', 3, 2)]:
            with self.assertRaises(ValueError):
                gaps.missing_pair(w, i, j)
        for slip in [(1, 'n'), (0, 'z'), (-1, 'n')]:
            with self.assertRaises(ValueError):
                gaps.missing_pair('konnichiha', 1, 2, slip)
        with self.assertRaises(ValueError):
            gaps.example('abcd', random.Random(3), 'unknown')

    def test_mixed_examples(self):
        r = random.Random(11)
        for word in ('arigatou', 'syuugakuryokou', 'iiyoneee'):
            for _ in range(80):
                x, e, g = sample = gaps.example(word, r, 'mixed')
                self.assertEqual(len(word) - 1, len(self.decode(sample, word)))
                errors = [(ALPHABET[a], ALPHABET[b]) for a, b in zip(x[1:-1], e[1:-1]) if a != b]
                self.assertEqual(1, len(errors))
                self.assertIn(errors[0][0], NEAR[errors[0][1]])
                self.assertEqual(1, sum(z != EMPTY for z in g[1:]))

    def test_uses_train_only_and_does_not_change_default_batches(self):
        sets = ([('a', ['arigatou', 'abc', 'a' * 21])], [('b', ['konnichiwa'])], [])
        with patch.object(cnn, 'split', return_value=sets):
            cnn.prepare('.', [], .055)
            usual = cnn.make_batch((42, 120))
            cnn.prepare('.', [], .055, .1)
            self.assertEqual(cnn.GAP_WORDS, [('arigatou',)])
            sample = cnn.make_batch((42, 120))
            self.assertFalse(np.array_equal(sample, usual))
            np.testing.assert_array_equal(sample, cnn.make_batch((42, 120)))
            cnn.prepare('.', [], .055, 0.)
            self.assertIsNone(cnn.GAP_WORDS)
            np.testing.assert_array_equal(usual, cnn.make_batch((42, 120)))

    def test_legacy_settings_and_incompatible_resume(self):
        args = Namespace(gap_rate=0., mix=0., swaps=.055, lr=.00007, temperature=1.7,
                         batch=192, steps=6000, interval=500, teacher=None, teacher_sha=None)
        self.assertNotIn('gap_rate', stages.config(args))
        args.gap_rate = .1
        self.assertEqual(.1, stages.config(args)['gap_rate'])
        for invalid in [-.1, .31, float('nan')]:
            args.gap_rate = invalid
            with self.assertRaises(ValueError):
                stages.config(args)


if __name__ == '__main__':
    main()
