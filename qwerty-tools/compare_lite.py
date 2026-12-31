# SPDX-License-Identifier: GPL-3.0-or-later
"""Run the app's actual Lite.NETWORK against a frozen evaluation schedule."""
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile


def run():
    tools = Path(__file__).resolve().parent
    jar = tools / "build/libs/panta-mozkey.jar"
    dictionary = tools.parent / "patches/src/main/resources/panta/meltype/meltype_dict.zip"
    schedule, training = map(Path, sys.argv[1:])
    report = json.loads((training / "metrics.json").read_text(encoding="utf8"))
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        runner = root / "runner"
        runner.mkdir()
        java = ["java", "-XX:ActiveProcessorCount=2", "-Xmx900m"]
        javac = ["javac", "-J-XX:ActiveProcessorCount=2", "-encoding", "UTF-8", "--release", "11",
                 "-cp", jar, "-d"]
        subprocess.run([*javac, runner, tools/"JapaneseBenchmark.java", tools/"AdaptiveBenchmark.java",
                        tools/"BlindEval.java"], check=True)
        for name in ("current", "control", "distilled"):
            sub = root / name
            sub.mkdir()
            if name != "current":
                model = (training / name / "romaji-v1.bin").resolve()
                if hashlib.sha256(model.read_bytes()).hexdigest() != report[name]:
                    raise ValueError("unexpected checkpoint")
                # The production lightweight path uses a lazy static model.
                # Compile that class in isolation, never edit the source tree.
                bridge = sub / "extensions/panta-extension/src/main/java/dev/mozkey/bridge"
                bridge.mkdir(parents=True)
                subprocess.run([sys.executable, tools/"embed_model.py", model], cwd=sub, check=True)
                subprocess.run([*javac, sub, bridge/"RomanLiteWeights.java"], check=True)
            cp = os.pathsep.join(map(str, (sub, runner, jar)))
            print(name, flush=True)
            subprocess.run([*java, "-cp", cp, "dev.mozkey.bridge.BlindEval",
                            dictionary, schedule, "lite"], check=True)


if __name__ == "__main__":
    run()
