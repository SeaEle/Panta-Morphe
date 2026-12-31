# SPDX-License-Identifier: GPL-3.0-or-later
"""Exclude both frozen short-gesture evaluation folds before making geometry data."""
from pathlib import Path
import sys,hashlib

SHORT_DIGEST='c2d1173920d04abc2315ccced1a68cedff782bed452459f21aff948cd4c3f2e4'
def rows(source,trial):
    assert hashlib.sha256(source.read_bytes().replace(b'\r\n',b'\n')).hexdigest()==SHORT_DIGEST
    groups={x:[] for x in ["twoThree","four"]}
    for line in source.read_text(encoding="utf-8-sig").splitlines():
        word,spelling=line.split('\t')
        if (hashlib.sha256(word.encode()).digest()[0]&1)!=int(trial):continue
        k=spelling.split()[0]
        if len(set(k))<2:continue
        tag='twoThree' if len(k)<4 else 'four'
        groups[tag].append(tag+'\t'+word+'\t'+k)
    result=[]
    for tag,count in [('twoThree',96),('four',224)]:
        items=groups[tag]
        assert len(items)>=count
        items.sort(key=lambda s:hashlib.sha256(('brief-2/'+s).encode()).digest())
        result.extend(items[:count])
    return result

def training(source,output):
    excluded={r.split('\t')[1] for split in [True,False] for r in rows(source,split)}
    assert len(excluded)==640
    selected=[]
    for line in source.read_text(encoding="utf-8-sig").splitlines():
        word,spell=line.split('\t')
        h=int.from_bytes(hashlib.sha256(word.encode()).digest()[:4],"little")
        if h%100>=90 or word in excluded:continue
        for key in spell.split():
            if len(set(key))>=2:selected.append(word+'\t'+key)
    output.write_text('\n'.join(selected)+'\n',encoding='utf8',newline='\n')
    print(len(selected),'training spellings',hashlib.sha256(output.read_bytes()).hexdigest())

if __name__=="__main__":training(Path(sys.argv[1]),Path(sys.argv[2]))
