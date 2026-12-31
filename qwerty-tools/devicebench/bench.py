# SPDX-License-Identifier: GPL-3.0-or-later
"""Measure the real candidate engine in a throwaway, permissionless application."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import secrets
import subprocess
import tempfile
import zipfile


MODES = ("lite", "light", "standard", "full", "next")
SOURCE = Path(__file__).resolve().parent
SUFFIX = ".exe" if os.name == "nt" else ""


def run(*args, env=None, timeout=180):
    return subprocess.check_output([str(x) for x in args], env=env, timeout=timeout,
                                   encoding="utf-8", errors="replace").strip()


def digest(data):
    return hashlib.sha256(data).hexdigest()


def selection(schedule, count):
    if digest(schedule) != "89a16b18762db0388e5f5dcf88721cd358506dd33babba3e30dca1b1415706ce":
        raise ValueError("expected blind-v3.tsv from prepare_eval.py")
    # Rows within each profile are already randomly drawn by freeze_eval.py.
    # Interleave 13 profiles. The last four from each are for warmup only.
    lines = schedule.splitlines()
    indices = [*range(1796, 1800), *range(count)]
    return b"".join(lines[p * 1800 + i] + b"\n" for i in indices for p in range(13))


def build(cfg, work, pkg, assets):
    def jdk(cmd):
        return cfg.jdk / "bin" / (cmd + SUFFIX) if cfg.jdk else cmd

    def tool(cmd):
        return cfg.tools / (cmd + SUFFIX)

    manifest = work / "AndroidManifest.xml"
    manifest.write_text(f"""<manifest xmlns:android="http://schemas.android.com/apk/res/android"
        package="{pkg}" android:versionCode="1">
        <uses-sdk android:minSdkVersion="28" android:targetSdkVersion="36"/>
        <application android:testOnly="true" android:allowBackup="false"
          android:extractNativeLibs="true" android:label="Panta Model QA"/>
        <instrumentation android:name="dev.mozkey.bridge.ModelProbe" android:targetPackage="{pkg}"/>
        </manifest>""", encoding="utf-8")
    classes = work / "classes"
    classes.mkdir()
    run(jdk("javac"), "-J-XX:ActiveProcessorCount=2", "--release", "11", "-encoding", "UTF-8",
        "-cp", os.pathsep.join(map(str, (cfg.android, cfg.jar))), "-d", classes,
        SOURCE / "ModelProbe.java")
    java = [jdk("java"), "-XX:ActiveProcessorCount=2", "-Xmx1200m"]
    extra = ["--classpath", cfg.prefs] if cfg.prefs else []
    run(*java, "-cp", cfg.tools / "lib/d8.jar", "com.android.tools.r8.D8",
        "--min-api", "28", "--release", "--lib", cfg.android, *extra,
        "--output", work, cfg.jar, *classes.rglob("*.class"))
    raw, aligned, signed = (work / f"{n}.apk" for n in ("raw", "aligned", "signed"))
    run(tool("aapt2"), "link", "-I", cfg.android, "--manifest", manifest, "-o", raw)
    with zipfile.ZipFile(raw, "a") as package:
        for dex in work.glob("classes*.dex"):
            package.write(dex, dex.name)
        for name, content in assets.items():
            package.writestr(name, content)
    run(tool("zipalign"), "-f", "4", raw, aligned)
    key = work / "one-use.p12"
    env = dict(os.environ, ONE_USE_MODEL_PW=secrets.token_hex(24))
    run(jdk("keytool"), "-J-XX:ActiveProcessorCount=2", "-genkeypair", "-keystore", key,
        "-alias", "qa", "-keyalg", "RSA", "-keysize", "2048", "-validity", "2",
        "-dname", "CN=Panta synthetic benchmark", "-storepass:env", "ONE_USE_MODEL_PW", env=env)
    signer = [*java, "-jar", cfg.tools / "lib/apksigner.jar"]
    run(*signer, "sign", "--ks", key, "--ks-pass", "env:ONE_USE_MODEL_PW", "--out", signed,
        aligned, env=env)
    run(*signer, "verify", signed)
    if "uses-permission" in run(tool("aapt2"), "dump", "badging", signed):
        raise ValueError("unexpected permissions")
    return signed


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for flag in ("android", "tools", "jar", "native", "dict", "schedule", "output"):
        parser.add_argument("--" + flag, type=Path, required=True)
    for flag in ("jdk", "prefs", "lite", "full"):
        parser.add_argument("--" + flag, type=Path)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--device", required=True)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--modes", default=",".join(MODES))
    parser.add_argument("--per-profile", type=int, default=36)
    parser.add_argument("--rounds", type=int, default=1)
    cfg = parser.parse_args()
    modes = cfg.modes.split(",")
    if not all(m in MODES for m in modes) or len(modes) != len(set(modes)):
        parser.error("supply comma-separated distinct modes from " + ",".join(MODES))
    if not 1 <= cfg.per_profile <= 1796 or not 1 <= cfg.rounds <= 10:
        parser.error("choose 1 to 1796 rows per profile and 1 to 10 rounds")

    def adb(*args, timeout=180):
        return run(cfg.adb, "-s", cfg.serial, *args, timeout=timeout)

    def guard():
        if adb("shell", "getprop", "ro.product.model") != cfg.device:
            raise ValueError("target model changed")
        if "arm64-v8a" not in adb("shell", "getprop", "ro.product.cpu.abilist"):
            raise ValueError("ARM64 required")

    guard()
    samples = selection(cfg.schedule.read_bytes(), cfg.per_profile)
    dictionary = cfg.dict.read_bytes()
    if digest(dictionary) != "a08960776eaee661f260fe092b0e38872424d0d49320da9f109884be2e05208b":
        raise ValueError("unexpected dictionary")
    assets = {"assets/samples.tsv": samples, "assets/meltype_dict.zip": dictionary,
              "lib/arm64-v8a/libpanta_roman.so": cfg.native.read_bytes()}
    for mode, flag in (("light", "lite"), ("next", "full")):
        if mode in modes:
            path = getattr(cfg, flag)
            if not path:
                parser.error(f"--{flag} must point to the PQR2 candidate for {mode}")
            data = path.read_bytes()
            if not data.startswith(b"PQR2") or len(data) > 30_000_000:
                raise ValueError("unexpected candidate model")
            assets[f"assets/{flag}.bin"] = data
    info = {"sha256": {k: digest(v) for k, v in assets.items()}, "jar": digest(cfg.jar.read_bytes()),
            "modes": modes, "perProfile": cfg.per_profile, "rounds": cfg.rounds, "model": cfg.device}
    pkg = "dev.mozkey.bench.r" + secrets.token_hex(6)
    with tempfile.TemporaryDirectory() as folder:
        apk = build(cfg, Path(folder), pkg, assets)
        guard()
        if adb("shell", "pm", "list", "packages", pkg):
            raise ValueError("package already installed")
        with cfg.output.open("x", encoding="utf-8") as report:
            print(json.dumps(info), file=report, flush=True)
            if "Success" not in adb("install", "-t", apk):
                raise RuntimeError("installation rejected")
            try:
                for i in range(cfg.rounds):
                    for mode in modes if i % 2 == 0 else reversed(modes):
                        print(f"measuring {mode}, round {i+1}", flush=True)
                        result = adb("shell", "am", "instrument", "-w", "-e", "mode", mode,
                                     pkg + "/dev.mozkey.bridge.ModelProbe", timeout=900)
                        output = dict(row.split("=", 1) for row in result.splitlines()
                                      if row.startswith("INSTRUMENTATION_RESULT: ") and "=" in row)
                        if "INSTRUMENTATION_RESULT: aggregate" not in output:
                            raise RuntimeError(output.get("INSTRUMENTATION_RESULT: failure",
                                                          "no benchmark response"))
                        record = json.loads(output["INSTRUMENTATION_RESULT: aggregate"])
                        if record["mode"] != mode or record["query"]["count"] != cfg.per_profile * 13:
                            raise RuntimeError("incomplete measurement")
                        record["round"] = i + 1
                        print(json.dumps(record), file=report, flush=True)
                        print(json.dumps(record), flush=True)
            finally:
                if "Success" not in adb("uninstall", pkg):
                    raise RuntimeError("remove temporary package " + pkg)
                print("temporary benchmark removed", flush=True)


if __name__ == "__main__":
    main()
