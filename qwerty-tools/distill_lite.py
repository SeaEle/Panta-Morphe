# SPDX-License-Identifier: GPL-3.0-or-later
"""Paired PQR1 fine-tuning experiment. Writes candidates only, never the app sources."""
import argparse
import hashlib
import json
import math
from pathlib import Path

import torch
import hard_edits
import train_edits as lite
import train_gpu as gpu


def checked(path, expected):
    if hashlib.sha256(path.read_bytes()).hexdigest() != expected:
        raise ValueError("unexpected training input: " + path.name)
    return path


def main():
    p = argparse.ArgumentParser()
    for name in ("words", "student", "teacher", "out"):
        p.add_argument(name, type=Path)
    p.add_argument("--steps", type=int, default=2400)
    p.add_argument("--batch", type=int, default=512)
    args = p.parse_args()
    if min(args.steps, args.batch) < 1:
        p.error("positive steps and batch size required")
    torch.set_num_threads(2)
    torch.set_num_interop_threads(1)
    torch.manual_seed(310045)
    device = "cuda" if torch.cuda.is_available() else "cpu"
    checked(args.words, "23d120a0c640041a8ae2d7d66425bb96037c4a74a38f6b7b922eff41d3adcb9f")
    checked(args.teacher, "efcb2fb2007d37122d1e6028a9b39d5635f68b0e377d06ad28d83280f6c9eedc")
    checked(args.student, "8327c995e5d59a76fe036b782cd7489ef23fba5a01208d0269fd44ee4eb21905")
    args.out.mkdir(parents=True, exist_ok=False)
    state = torch.load(args.teacher, weights_only=True, map_location="cpu")
    teacher = gpu.Residual(state["width"])
    teacher.load_state_dict(state["net"])
    teacher.to(device).eval().requires_grad_(False)
    start = torch.load(args.student, weights_only=True, map_location="cpu")
    nets = [lite.Network(), lite.Network()]
    for net in nets:
        net.load_state_dict(start)
        net.to(device).train()
    opts = [torch.optim.AdamW(n.parameters(), lr=.00045, weight_decay=.001) for n in nets]
    # Select source readings before generating errors. No development/test readings.
    train = lite.split(args.words)[0]
    gpu.prepare(args.words, hard_edits.confusables([keys for _, keys in train]))
    for step in range(args.steps):
        packed = gpu.make_batch((310045 + step, args.batch))
        x, e, g = torch.from_numpy(packed).to(device).long()
        with torch.no_grad():
            soft = teacher(x)
        for net, opt, mix in zip(nets, opts, (0., .28)):
            opt.param_groups[0]["lr"] = .00005 + .0002 * (1 + math.cos(math.pi * step / args.steps))
            opt.zero_grad(set_to_none=True)
            y = net(x)
            objective = lite.loss(y, x, e, g)
            if mix:
                objective = (1-mix)*objective + mix*hard_edits.soft_loss(y, soft, e, g)
            objective.backward()
            torch.nn.utils.clip_grad_norm_(net.parameters(), 1.)
            opt.step()
        if (step+1) % 300 == 0:
            print("steps", step+1, flush=True)
    report = dict(examples=args.steps*args.batch, train_readings=len(train), device=device, torch=torch.__version__)
    for net, name in zip(nets, ("control", "distilled")):
        folder = args.out / name
        folder.mkdir()
        report[name] = lite.export(net.cpu().eval(), folder)
        if (folder / "romaji-v1.bin").stat().st_size != 40012:
            raise ValueError("PQR1 size changed")
    (args.out / "metrics.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
    print(json.dumps(report))


if __name__ == "__main__":
    main()
