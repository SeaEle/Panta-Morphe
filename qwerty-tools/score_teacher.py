# SPDX-License-Identifier: GPL-3.0-or-later
"""Compare the trained offline teacher to its own frozen base, on identical keys."""
import argparse
import json
from pathlib import Path

import torch

from distill_stages import teacher_from
from score_keys import corrected_scores, frozen_cases, measure
from train_teacher import Teacher


def predict(model, keys):
    # Use the same precision for teacher and base and the same decoder as PQR2.
    return corrected_scores(model(keys).float(), keys)


def run(args):
    torch.set_num_threads(2)
    torch.set_num_interop_threads(1)
    torch.backends.cudnn.allow_tf32 = False
    torch.backends.cuda.matmul.allow_tf32 = False
    if args.device == 'cuda':
        free, capacity = torch.cuda.mem_get_info()
        if free < 7 * 1024**3:
            raise RuntimeError('not enough free GPU memory for scoring')
        torch.cuda.set_per_process_memory_fraction(5 * 1024**3 / capacity)
    cases = frozen_cases(args.schedule)
    teacher = teacher_from(args.teacher, args.sha256).to(args.device)
    if not isinstance(teacher, Teacher):
        raise ValueError('expected a residual Transformer')
    for label, net in (('base', teacher.base), ('teacher', teacher)):
        total, hit = measure(net, cases, args.device, predict)
        print(json.dumps(dict(sha256=args.sha256, model=label, hit=hit, total=total)), flush=True)


if __name__ == '__main__':
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('schedule', type=Path)
    cli.add_argument('teacher', type=Path)
    cli.add_argument('--sha256', required=True)
    cli.add_argument('--device', choices=('cpu', 'cuda'), default='cuda')
    run(cli.parse_args())
