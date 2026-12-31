# SPDX-License-Identifier: GPL-3.0-or-later
"""Build a benchmark-only fork JAR without changing the checkout or the APK."""
import argparse
import hashlib
from pathlib import Path
import struct
import subprocess
from tempfile import TemporaryDirectory
from zipfile import ZipFile

import embed_model
from prepare_eval import DEFAULT_JAR, jdk

SLOTS = {
    'ultra': ('RomanLiteWeights', 96, 250484),
    'standard': ('RomanWeights', 160, 662004),
    'helper': ('RomanLargeWeights', 384, 3650612),
}
PACKAGE = 'dev/mozkey/bridge/'


def validate(file, slot):
    _, expected, size = SLOTS[slot]
    if file.stat().st_size != size:
        raise ValueError('incorrect size for ' + slot)
    data = file.read_bytes()
    embed_model.validate(data)
    if struct.unpack_from('<4sHH', data) != (b'PQR2', expected, 9):
        raise ValueError('wrong model shape for ' + slot)
    return hashlib.sha256(data).hexdigest()


def write_jar(source, output, updates):
    if not updates or not updates.keys() <= {PACKAGE + v[0] + '.class' for v in SLOTS.values()}:
        raise ValueError('supply only model classes')
    with ZipFile(source) as previous:
        names = previous.namelist()
        if (len(names) != len(set(names)) or PACKAGE + 'RomanModels.class' in names
                or not updates.keys() <= set(names) or any(n.endswith(('.SF', '.RSA', '.DSA', '.EC'))
                                                          for n in names)):
            raise ValueError('supply an unsigned fork JAR with the original model loaders')
        with ZipFile(output, 'x') as dest:
            for name in names:
                data = updates[name] if name in updates else previous.read(name)
                dest.writestr(previous.getinfo(name), data)
    with ZipFile(source) as previous, ZipFile(output) as saved:
        if saved.namelist() != previous.namelist() or any(
                saved.read(n) != (updates[n] if n in updates else previous.read(n)) for n in names):
            raise RuntimeError('archive verification failed')


def build(jar, output, choices):
    if not choices:
        raise ValueError('supply at least one model')
    if output.exists() or output.is_symlink():
        raise FileExistsError(output)
    with TemporaryDirectory() as temp:
        root = Path(temp)
        src = root / 'extensions/panta-extension/src/main/java' / PACKAGE
        src.mkdir(parents=True)
        classes = root / 'classes'
        classes.mkdir()
        files = []
        for slot, path in choices.items():
            name = SLOTS[slot][0]
            digest = validate(path, slot)
            embed_model.embed(path, large=slot == 'helper', ultra=slot == 'ultra', root=root)
            generated = src / (name + '.java')
            if '// SHA-256 ' + digest not in generated.read_text(encoding='utf8'):
                raise RuntimeError('input changed during generation')
            print(slot, digest)
            files.append(generated)
        subprocess.run([jdk('javac'), '-J-XX:ActiveProcessorCount=2', '--release', '11', '-g', '-proc:none',
                        '-encoding', 'UTF-8', '-cp', jar, '-d', classes, *files], check=True)
        updates = {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')}
        if len(updates) != len(choices):
            raise RuntimeError('unexpected class count')
        write_jar(jar, output, updates)
    print('jar', hashlib.sha256(output.read_bytes()).hexdigest())


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('output', type=Path)
    parser.add_argument('--jar', type=Path, default=DEFAULT_JAR)
    for slot in SLOTS:
        parser.add_argument('--' + slot, type=Path)
    args = parser.parse_args()
    build(args.jar, args.output, {s: vars(args)[s] for s in SLOTS if vars(args)[s]})
