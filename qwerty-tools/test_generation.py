# SPDX-License-Identifier: GPL-3.0-or-later
"""CPU smoke tests for the synthetic training and isolated model comparison."""
from pathlib import Path
import random
import tempfile
import unittest

import torch

import score_keys
import train_edits
import train_gpu
from embed_model import validate


class GenerationTest(unittest.TestCase):
    def setUp(self):
        torch.set_num_threads(2)
        torch.manual_seed(32)

    def test_width_expansion_preserves_predictions(self):
        source = train_gpu.Residual(96).eval()
        dest = train_gpu.Residual(192).eval()
        train_gpu.widen(dest, source)
        x = torch.randint(0, 38, (12, 18))
        x[:4, 11:] = 38
        torch.testing.assert_close(dest(x), source(x), rtol=1e-4, atol=1e-5)
        self.assertFalse(torch.equal(*dest.layers[1].weight.chunk(2, 1)))
        with self.assertRaises(ValueError):
            train_gpu.widen(source, dest)

    def test_transpositions_are_reversible(self):
        for text in ('arigatou', 'konnichiha', 'aaaaa', 'abcde'):
            for seed in range(12):
                x, e, g = train_gpu.swap_example(text, random.Random(seed))
                self.assertEqual([train_edits.BOS, train_edits.EOS], [x[0], x[-1]])
                self.assertEqual(text, ''.join(train_edits.ALPHABET[j] for j in e[1:-1]))
                self.assertTrue(all(j == train_edits.EMPTY for j in g[1:]))
                changed = [i for i in range(1, len(x)-1) if x[i] != e[i]]
                if len(set(text)) == 1:
                    self.assertFalse(changed)
                else:
                    self.assertEqual([changed[0], changed[0]+1], changed)
                    self.assertEqual([x[i] for i in changed], [e[i] for i in reversed(changed)])

    def test_quantized_networks_and_padding(self):
        x = torch.tensor([[36, 1, 2, 3, 37, 38], [36, 28, 7, 0, 6, 37]])
        for width, expected in ((56, 40012), (96, 250484), (768, 14377268)):
            with self.subTest(width=width), torch.inference_mode():
                if width == 56:
                    net = train_edits.Network().eval()
                    with tempfile.TemporaryDirectory() as td:
                        train_edits.export(net, Path(td))
                        raw = (Path(td) / 'romaji-v1.bin').read_bytes()
                else:
                    net = train_gpu.Residual(width).eval()
                    raw = train_gpu.encode(net)
                self.assertEqual(expected, len(raw))
                with self.assertRaises(ValueError):
                    validate(raw[:-1])
                model = score_keys.unpack(raw, 'cpu')
                together = score_keys.infer(model, x)
                alone = score_keys.infer(model, x[:1, :5])
                torch.testing.assert_close(together[:1, :5], alone, atol=2e-5, rtol=1e-4)
                truth = net(x)
                truth[:, :, 53] += .91629073
                truth[0, 1, 1] += .597837
                truth[0, 2, 2] += .597837
                truth[0, 3, 3] += .597837
                truth[1, 2, 7] += .597837
                truth[1, 3, 0] += .597837
                truth[1, 4, 6] += .597837
                # Allow for per-channel int8 rounding in the serialized model.
                torch.testing.assert_close(together, truth, rtol=.02, atol=.015)


if __name__ == '__main__':
    unittest.main()
