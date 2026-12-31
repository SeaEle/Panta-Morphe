# SPDX-License-Identifier: GPL-3.0-or-later
"""Rebuild the dictionary-only split and frozen schedule with Java 21 + Python 3.
No training runtime, APK, device, or personal files required. Use an empty output.
"""
from pathlib import Path
import argparse, hashlib, os, shutil, subprocess, sys

ROOT=Path(__file__).resolve().parent
DEFAULT_JAR=ROOT/'build/libs/panta-mozkey.jar'
DEFAULT_WORDS=ROOT.parent/'patches/src/main/resources/panta/meltype/meltype_dict.zip'
PIN={
    'meltype_dict.zip':'a08960776eaee661f260fe092b0e38872424d0d49320da9f109884be2e05208b',
    'words.tsv':'23d120a0c640041a8ae2d7d66425bb96037c4a74a38f6b7b922eff41d3adcb9f',
    'dev.tsv':'1296414ba5a796e885991b96bf56b8c440640c713b531f86b6d30698eebf1d1f',
    'test.tsv':'eb82291de1f9cb3f5313dccc53c06364042d053554227fba91b5eb51ff20d2ef',
    'blind-v3.tsv':'89a16b18762db0388e5f5dcf88721cd358506dd33babba3e30dca1b1415706ce'
}
def digest(raw):
    return hashlib.sha256(raw).hexdigest()
def check(name,raw):
    if digest(raw)!=PIN[name]:
        raise ValueError("Unexpected input "+name+": "+digest(raw))
    print(name,digest(raw))
def jdk(name):
    java=os.getenv("JAVA_HOME")
    if java:
        return str(Path(java)/'bin'/(name+('.exe' if os.name=='nt' else '')))
    exe=shutil.which(name)
    if not exe:raise RuntimeError('JDK 21 required')
    return exe
def main():
    p=argparse.ArgumentParser()
    p.add_argument("output",type=Path)
    p.add_argument("--jar",type=Path,default=ROOT/'core.jar' if (ROOT/'core.jar').exists() else DEFAULT_JAR)
    p.add_argument("--dict",type=Path,default=ROOT/'meltype_dict.zip' if (ROOT/'meltype_dict.zip').exists() else DEFAULT_WORDS)
    p.add_argument("--schedules-only",action="store_true",
                   help="Build and checksum the dictionary split and inputs without running a candidate engine.")
    args=p.parse_args()
    dest=args.output.resolve()
    if dest.exists() and any(dest.iterdir()):p.error('use a new output folder')
    dest.mkdir(parents=True,exist_ok=True)
    check('meltype_dict.zip',args.dict.read_bytes())
    test=dest/'classes'
    test.mkdir()
    classes=['TrainingWords','RankDataset','BlindEval','AdaptiveBenchmark','JapaneseBenchmark','NeuralBenchmark',
             'RegionalBenchmark','RegionalCoverage','TouchBenchmark','MixedTapBenchmark',
             'SentenceBenchmark','SentenceEdges','TraceBenchmark','EnglishBenchmark','SafetyBenchmark']
    if args.schedules_only:
        classes=['TrainingWords']
    subprocess.run([jdk('javac'),'-J-XX:ActiveProcessorCount=2','--release','11','-encoding','UTF-8',
                    '-cp',str(args.jar),'-d',str(test),*[str(ROOT/(f+'.java')) for f in classes]],check=True)
    cp=str(test)+os.pathsep+str(args.jar.resolve())
    def run(cls,*params,props=()):
        cmd=[jdk('java'),'-XX:ActiveProcessorCount=2','-XX:+UseSerialGC','-Xmx510m',
             '-Dstdout.encoding=UTF-8','-Dfile.encoding=UTF-8',*props,'-cp',cp,
             'dev.mozkey.bridge.'+cls,str(args.dict.resolve()),*map(str,params)]
        return subprocess.check_output(cmd)
    # The original schedules were frozen on Windows. Recreate CRLF even on Linux.
    raw=run('TrainingWords').replace(b'\r\n',b'\n').replace(b'\n',b'\r\n')
    check('words.tsv',raw)
    (dest/'words.tsv').write_bytes(raw)
    counts=[0,0,0]
    rows={'dev.tsv':[], 'test.tsv':[]}
    last=None
    for line in raw.splitlines(keepends=True):
        reading=line.split(b'\t')[0]
        if reading==last:raise ValueError('Reading duplicated')
        last=reading
        bucket=int.from_bytes(hashlib.sha256(reading).digest()[:4],'little')%100
        idx=0 if bucket<90 else 1 if bucket<95 else 2
        counts[idx]+=1
        if idx:rows['dev.tsv' if idx==1 else 'test.tsv'].append(line)
    print('train/dev/test',counts)
    if counts!=[139704,7803,7719]:raise RuntimeError("Split mismatch")
    for key,items in rows.items():
        data=b''.join(items)
        check(key,data)
        (dest/key).write_bytes(data)
    subprocess.run([sys.executable,str(ROOT/'freeze_eval.py'),str(dest/'test.tsv'),str(dest/'blind-v3.tsv')],check=True)
    check('blind-v3.tsv',(dest/'blind-v3.tsv').read_bytes())
    if args.schedules_only: return
    # Smoke checks intentionally use development data only.
    smoke=run('NeuralBenchmark',dest/'dev.tsv',props=('-Dstaged=true','-Dsamples=25'))
    if len(smoke.splitlines())!=8:raise AssertionError("Unexpected smoke results")
    (dest/'smoke.csv').write_bytes(smoke)
    print('Synthetic smoke complete. No evaluation scores read.')
if __name__=='__main__':main()
