# SPDX-License-Identifier: GPL-3.0-or-later
"""Compare Japanese candidate searches on fixed, synthetic inputs.

After prepare_eval.py and the qwerty-tools JAR build:
  python qwerty-tools/compare_generation.py local-build/eval local-build/reports
  python qwerty-tools/compare_generation.py local-build/eval local-build/reports \
      --lite tiny.bin --full large.bin
The second command reuses verified local baseline decisions. Only aggregate
counts are printed. Hits are candidate matches, not text commits.
"""
import argparse
from collections import defaultdict
from concurrent.futures import ThreadPoolExecutor
import csv
import hashlib
import math
import os
from pathlib import Path
import random
import re
import subprocess
import tempfile

import freeze_eval
from prepare_eval import check, DEFAULT_WORDS, DEFAULT_JAR, jdk

HERE = Path(__file__).resolve().parent
BRIDGE = HERE.parent / "extensions/panta-extension/src/main/java/dev/mozkey/bridge"
HELD_SHA = "22d7e8b39bee537d90caecbc217397b87e3afba8a0e5ca7da3bba6829b335b79"


def heldout(test, blind):
    """Unused source readings, including exclusion of both parts of blind compounds."""
    lexicon = dict(r.split("\t") for r in test.read_text(encoding="utf8").splitlines())
    used = {r.split("\t")[1] for r in blind.read_text(encoding="utf8").splitlines()}
    for word in tuple(used):
        for i in range(1, len(word)):
            if word[:i] in lexicon and word[i:] in lexicon:
                used.update([word[:i], word[i:]])
    rng = random.Random(310102)
    freeze_eval.RNG = rng
    rows = []
    for word, spelling in sorted(lexicon.items()):
        if word in used:
            continue
        keys = rng.choice([k for k in spelling.split() if re.fullmatch(r"[a-z]{4,24}", k)])
        for label in ("neighbor", "missing", "swap", "two-missing", "clean"):
            typed = freeze_eval.corrupt(keys, label)
            if typed:
                rows.append((label, word, keys, typed))
    # Separate safety controls. These phrases can occur in the correction dictionary.
    regions = (HERE / "regions.txt").read_text(encoding="utf8").splitlines()
    for line in regions:
        for word in line.split()[1:]:
            rows.append(("guard-regional", word, "-", "-"))
    for token in ("Android17 Pixel10Pro Panta-Morphe GitHub Kotlin IPv6 SwiftKey Gboard "
                  "Windows11 Microsoft365 UTF8 api_v2 jp.example.test 12:30 2026/06/07 "
                  "5じ30ぷん 1かい 4がつ 2つ 第3回 18.8.3 600えん 3ぷん 7人").split():
        rows.append(("guard-identifiers", token, "-", "-"))
    data = ("\n".join("\t".join(row) for row in rows) + "\n").encode("utf8")
    sha = hashlib.sha256(data).hexdigest()
    if sha != HELD_SHA:
        raise ValueError("Unexpected second evaluation schedule: " + sha)
    return data


OMISSIONS_SHA = "6fe1611d1ec69835cf6158c1955683039ee95d40d325c358ce03cfe329efa433"


def omissions(test):
    """New corruptions of held-out readings. No training sampler dependency."""
    check("test.tsv", test.read_bytes())
    rng = random.Random(340919)
    choices = {}
    for row in test.read_text(encoding="utf8").splitlines():
        word, keys = row.split("\t")
        good = [s for s in keys.split() if re.fullmatch("[a-z]{7,20}", s)]
        if good:
            choices[word] = good
    rows = []
    for word in rng.sample(sorted(choices), 3000):
        keys = rng.choice(choices[word])
        n = len(keys)
        anchor = rng.randrange(1, n - 2)
        i, j = sorted(rng.sample(range(n - 1), 2))
        missing, slip = rng.sample(range(n), 2)
        mixed = list(keys)
        mixed[slip] = rng.choice(freeze_eval.NEAR[keys[slip]])
        del mixed[missing]
        for label, typed in (("head-pair", keys[2:]), ("tail-pair", keys[:-2]),
                             ("inside-pair", keys[:anchor] + keys[anchor+2:]),
                             ("apart", keys[:i] + keys[i+1:j+1] + keys[j+2:]),
                             ("mixed", "".join(mixed)), ("clean-taps", keys),
                             ("prefix", keys[:-rng.randint(1, min(n - 4, 4))])):
            rows.append((label, word, keys, typed))
    data = ("\n".join("\t".join(row) for row in rows) + "\n").encode("utf8")
    if hashlib.sha256(data).hexdigest() != OMISSIONS_SHA:
        raise ValueError("Unexpected omission schedule: " + hashlib.sha256(data).hexdigest())
    return data


def schedules(folder, gaps=False):
    test = folder / "test.tsv"
    if gaps:
        return (("omissions", omissions(test)), ("empty", b""))
    blind = folder / "blind-v3.tsv"
    for path in (blind, test):
        check(path.name, path.read_bytes())
    return (("blind", blind.read_bytes()), ("held", heldout(test, blind)))


def build(folder, jar):
    # Count actual scores() entries on each network, including runs returning no
    # candidates. No instrumentation in the application or production sources.
    source = (BRIDGE / "RomanNet.java").read_text(encoding="utf8")
    marker = "float[] scores(String keys,java.util.function.BooleanSupplier cancelled) {"
    if source.count(marker) != 1:
        raise ValueError("Check RomanNet score entry point")
    copy = folder / "RomanNet.java"
    copy.write_text(source.replace(marker, marker + "\n        GenerationEval.invoked(this);"), encoding="utf8")
    files = [HERE / (s + ".java") for s in ("JapaneseBenchmark", "AdaptiveBenchmark", "GenerationEval")]
    subprocess.run([jdk("javac"), "-J-XX:ActiveProcessorCount=2", "--release", "11",
                    "-encoding", "UTF-8", "-cp", jar, "-d", folder, copy, *files], check=True)
    return hashlib.sha256(b"".join(p.read_bytes() for p in [jar, copy, *files])).digest()


def score(mode, binary, out, runners, fingerprint, count):
    signature = hashlib.sha256(fingerprint + mode.encode("ascii") +
                               (binary.read_bytes() if binary else b"")).digest()
    path = out / (mode + ".flags")
    saved = path.read_bytes() if path.exists() else b""
    if saved[:32] == signature and len(saved) == count + 64 and saved[32:64] == hashlib.sha256(saved[64:]).digest():
        return saved[64:]
    print("Evaluating", mode, flush=True)
    commands = [[*runner, mode] + ([binary] if binary else []) for runner in runners]
    # Stride through all profiles equally. Preserve the original order for
    # paired analysis even if the JVM processes complete in a different order.
    merged = bytearray(count)
    with ThreadPoolExecutor(max_workers=len(commands)) as pool:
        for i, shard in enumerate(pool.map(subprocess.check_output, commands)):
            merged[i::len(commands)] = shard
    data = bytes(merged)
    if len(data) != count or not any(x & 64 for x in data) or (
            mode.endswith("full") != any(x & 128 for x in data)):
        raise ValueError("Check model activation for " + mode)
    path.write_bytes(signature + hashlib.sha256(data).digest() + data)
    return data


def report(output, rows, scores, references=None):
    # Use exactly the same typo denominator as blind-v3. clean-taps is a
    # separate composition check, even if the composer disagrees with a word.
    cases = defaultdict(list)
    for i, (schedule, label, word) in enumerate(rows):
        cases[schedule + "/" + label].append(i)
        if label not in ("clean", "clean-taps", "prefix", "compound") and not label.startswith("guard-"):
            cases[schedule + "/errors"].append(i)
    header = ("set,model,n,need,top1,top2,top4,wrongOnError,offeredOnExact,changedExact,"
              "primary,secondary,baseline,gain2,loss2,gain4,loss4,delta2_pp,se2_pp")
    with (output / "comparison.csv").open("w", newline="", encoding="utf8") as file:
        writer = csv.writer(file)
        writer.writerow(header.split(","))
        print(header)
        for name, data in scores.items():
            reference = {"new-lite": "lite", "new-full": "full", "full": "standard"}.get(name, name)
            if references is not None:
                reference = references[name]
            base = scores[reference]
            for group, indices in cases.items():
                if any((base[i] ^ data[i]) & 1 for i in indices):
                    raise ValueError("Input differs from baseline")
                def count(mask, value=None):
                    return sum(data[i] & mask == (mask if value is None else value) for i in indices)

                def changes(mask):
                    return [sum(bool(data[i] & mask) == desired and bool(base[i] & mask) != desired
                                for i in indices) for desired in (True, False)]

                need = count(1)
                gain, loss = changes(8)
                # Paired delta and clustered standard error, since the same
                # source reading can appear in more than one mutation profile.
                delta, se = "", ""
                if need:
                    p = (gain - loss) / need
                    delta = round(100 * p, 4)
                    residuals = defaultdict(float)
                    for i in indices:
                        if data[i] & 1:
                            residuals[rows[i][2]] += int(bool(data[i] & 8)) - int(bool(base[i] & 8)) - p
                    n = len(residuals)
                    if n > 1:
                        variance = sum(r*r for r in residuals.values()) * n / (n - 1)
                        se = round(100 * math.sqrt(variance) / need, 4)
                result = [group, name, len(indices), need, count(4), count(8), count(16),
                          count(33), count(3, 2), count(33, 32), count(64), count(128),
                          reference, gain, loss, *changes(16), delta, se]
                writer.writerow(result)
                if group.endswith("/errors"):
                    print(",".join(map(str, result)), flush=True)


def run():
    parser = argparse.ArgumentParser()
    parser.add_argument("schedule", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--jar", type=Path, default=DEFAULT_JAR)
    parser.add_argument("--lite", type=Path)
    parser.add_argument("--full", type=Path)
    parser.add_argument("--dict", type=Path, default=DEFAULT_WORDS)
    parser.add_argument("--workers", type=int, choices=range(1, 9), default=1,
                        help="Independent JVMs for synthetic evaluation, reserve CPU and memory for other apps")
    parser.add_argument("--omissions", action="store_true",
                        help="use a separate two-key omission schedule and output directory")
    args = parser.parse_args()
    selected = schedules(args.schedule, args.omissions)
    check(args.dict.name, args.dict.read_bytes())
    args.output.mkdir(parents=True, exist_ok=True)
    rows = [(name, *line.split("\t")[:2]) for name, data in selected
            for line in data.decode("utf8").splitlines()]
    with tempfile.TemporaryDirectory() as tmp:
        folder = Path(tmp)
        fingerprint = build(folder, args.jar) + bytes.fromhex(OMISSIONS_SHA if args.omissions else HELD_SHA)
        runners = []
        original = selected[0][1].splitlines(keepends=True)
        additional = selected[1][1].splitlines(keepends=True)
        for i in range(args.workers):
            # Each child gets an immutable slice of the already verified data.
            first, last = folder / f"blind-{i}.tsv", folder / f"held-{i}.tsv"
            first.write_bytes(b"".join(original[i::args.workers]))
            offset = (i - len(original)) % args.workers
            last.write_bytes(b"".join(additional[offset::args.workers]))
            runners.append([jdk("java"), f"-XX:ActiveProcessorCount={max(1, 2//args.workers)}",
                            "-XX:+UseSerialGC", "-Xmx900m", "-cp", os.pathsep.join(map(str, (folder, args.jar))),
                            "dev.mozkey.bridge.GenerationEval", args.dict, first, last])
        scores = {}
        for name, binary in (("lite", None), ("standard", None), ("full", None),
                             ("new-lite", args.lite), ("new-full", args.full)):
            if name.startswith("new") and not binary:
                continue
            if binary:
                print(name, binary.stat().st_size, hashlib.sha256(binary.read_bytes()).hexdigest())
            scores[name] = score(name, binary, args.output, runners, fingerprint, len(rows))
        report(args.output, rows, scores)


if __name__ == "__main__":
    run()
