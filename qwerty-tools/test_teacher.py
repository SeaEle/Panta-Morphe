# SPDX-License-Identifier: GPL-3.0-or-later
"""Small local smoke tests. No GPU, external data or device access."""
from pathlib import Path
import tempfile
import unittest

import torch

import distill_stages as kd
import train_gpu as cnn
import train_teacher as big
from train_edits import BOS, EMPTY, EOS, PAD, loss


class TeacherTest(unittest.TestCase):
    def setUp(self):
        torch.set_num_threads(2)
        torch.manual_seed(33)
        self.keys = torch.tensor([[BOS, 0, 2, EOS, PAD], [BOS, 4, 5, 6, EOS]])
        self.e = torch.tensor([[-100, 0, 2, -100, -100], [-100, 4, 5, 7, -100]])
        self.g = torch.tensor([[-100, EMPTY, EMPTY, 1, -100],
                               [-100, EMPTY, EMPTY, EMPTY, EMPTY]])

    def test_source_frozen_and_residual(self):
        net = big.Teacher(cnn.Residual(96), 64, 2).train()
        before = net.base.norm[0].running_mean.clone()
        self.assertFalse(net.base.training)
        torch.testing.assert_close(net(self.keys), net.base(self.keys))
        opt = torch.optim.SGD(net.parameters(), lr=.1)
        for _ in range(2):
            opt.zero_grad(set_to_none=True)
            loss(net(self.keys), self.keys, self.e, self.g).backward()
            opt.step()
        self.assertGreater(net.blocks[0].qkv.weight.grad.abs().sum().item(), 0)
        self.assertTrue(all(p.grad is None for p in net.base.parameters()))
        torch.testing.assert_close(before, net.base.norm[0].running_mean)
        self.assertFalse(torch.equal(net(self.keys), net.base(self.keys)))

    def test_padding_and_no_cross_row(self):
        net = big.Teacher(cnn.Residual(96), 64, 2).eval()
        with torch.no_grad():
            net.output.weight.normal_(std=.2)
            first = net(self.keys)[0, :4]
            solo = net(self.keys[0:1, :4])[0]
            torch.testing.assert_close(first, solo, rtol=.0001, atol=1e-5)
            changed = self.keys.clone()
            changed[1, 2] = 12
            torch.testing.assert_close(first, net(changed)[0, :4])

    def test_soft_masks_and_control(self):
        z = torch.randn(2, 5, 54, requires_grad=True)
        t = torch.randn(2, 5, 54, requires_grad=True)
        torch.testing.assert_close(kd.objective(z, None, self.keys, self.e, self.g, 0, 1.7),
                                   loss(z, self.keys, self.e, self.g))
        kd.objective(z, t, self.keys, self.e, self.g, .32, 1.7).backward()
        self.assertIsNone(t.grad)
        self.assertTrue(torch.isfinite(z.grad).all())
        self.assertEqual(z.grad[0, 4].abs().sum().item(), 0)
        self.assertEqual(z.grad[0, 0].abs().sum().item(), 0)
        self.assertEqual(z.grad[0, 3, :27].abs().sum().item(), 0)
        self.assertGreater(z.grad[0, 3, 27:].abs().sum().item(), 0)

    def test_checkpoint_and_export(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / 'model.pt'
            net = big.Teacher(cnn.Residual(96), 64, 2)
            for state, model in ((dict(width=64, depth=2, weights=net.state_dict()), net),
                                 (dict(width=96, net=net.base.state_dict()), net.base)):
                big.atomic_save(state, path)
                with self.assertRaises(ValueError):
                    kd.teacher_from(path, '0' * 64)
                copy = kd.teacher_from(path, kd.sha(path))
                torch.testing.assert_close(copy(self.keys), model.eval()(self.keys))
                self.assertFalse(copy.training)
                self.assertFalse(any(p.requires_grad for p in copy.parameters()))
        self.assertEqual(len(cnn.encode(copy)), 250484)

    def test_selective_loss_all_correct_and_all_wrong(self):
        labels = torch.stack((self.e, self.g), -1)
        logits = torch.randn(*self.keys.shape, 54, requires_grad=True)
        for agree in (True, False):
            choices = labels.clamp_min(0) if agree else (labels.clamp_min(0) + 1) % 27
            teacher = torch.zeros(*self.keys.shape, 2, 27)
            teacher.scatter_(-1, choices.unsqueeze(-1), 8.)
            teacher = teacher.flatten(2).requires_grad_()
            predicted = kd.agreement(teacher, self.keys, self.e, self.g)
            self.assertTrue(torch.equal(predicted, (labels != -100) & agree))
            args = logits, teacher, self.keys, self.e, self.g
            selective = kd.objective(*args, .32, 1.7, True)
            old = kd.objective(*args, .32 if agree else 0, 1.7)
            torch.testing.assert_close(selective, old)
            torch.testing.assert_close(torch.autograd.grad(selective, logits)[0],
                                       torch.autograd.grad(old, logits)[0])
            self.assertIsNone(teacher.grad)

    def test_wrong_head_keeps_ground_truth_while_other_head_can_be_softened(self):
        logits = torch.zeros(*self.keys.shape, 54, requires_grad=True)
        answer = torch.zeros_like(logits)
        # The copy and empty priors win small disagreements. A teacher
        # asking to drop an observed key or miss the EOS insertion is vetoed.
        answer[:, :, 10] = .3
        answer[:, :, 27 + 10] = .5
        answer[0, 1, 26] = 5.
        consent = kd.agreement(answer, self.keys, self.e, self.g)
        self.assertEqual([False, True], consent[0, 1].tolist())
        self.assertEqual([True, True], consent[0, 2].tolist())
        self.assertEqual([False, False], consent[0, 3].tolist())
        gated = kd.objective(logits, answer, self.keys, self.e, self.g, .32, 1.7, True)
        supervised = loss(logits, self.keys, self.e, self.g)
        g1 = torch.autograd.grad(gated, logits)[0]
        g2 = torch.autograd.grad(supervised, logits)[0]
        torch.testing.assert_close(g1[0, 1, :27], g2[0, 1, :27])
        self.assertFalse(torch.equal(g1[0, 1, 27:], g2[0, 1, 27:]))
        torch.testing.assert_close(g1[0, 3], g2[0, 3])
        self.assertEqual(0., g1[0, 4].abs().sum().item())

    def test_clean_guard(self):
        first = dict(untouched=966)
        self.assertTrue(kd.eligible(dict(untouched=961), first))
        self.assertFalse(kd.eligible(dict(untouched=960), first))

    def test_untrained_teacher_and_base_use_the_same_key_score(self):
        import score_teacher
        from score_keys import measure
        net = big.Teacher(cnn.Residual(96), 64, 2).eval()
        rows = [('clean-taps', '', 'a', 'a'), ('prefix', '', 'abc', 'ab'),
                ('missing', '', 'abc', 'ac'), ('clean', '', 'abc', 'abc')]
        before = measure(net.base, rows, 'cpu', score_teacher.predict)
        self.assertEqual(before[0], {'clean-taps': 1, 'prefix': 1, 'missing': 1, 'errors': 1})
        self.assertEqual(before, measure(net, rows, 'cpu', score_teacher.predict))

    def test_features(self):
        coords = big.key_features()
        self.assertEqual(coords[PAD].abs().sum().item(), 0)
        self.assertEqual(coords[26 + 4, 0].item(), coords[ord('t') - 97, 0].item())
        self.assertLess(coords[26 + 4, 1].item(), coords[ord('t') - 97, 1].item())
        self.assertEqual(len(set(tuple(r.tolist()) for r in coords)), 39)


if __name__ == '__main__':
    unittest.main()
