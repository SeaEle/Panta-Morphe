# SPDX-License-Identifier: GPL-3.0-or-later
"""Gesture index, generated only from bundled dictionary spellings."""
import math, hashlib, struct, sys, zlib
from pathlib import Path
from build_readings import write

def build(source):
    if hashlib.sha256(source.read_bytes().replace(b'\r\n',b'\n')).hexdigest()!='b031f56dcc4c7ca58dfc5f2e21b7d4c6807a2da77728dc4055570d3616c22f01':
        raise ValueError('expected bundled dictionary spellings')
    xy={c:(x+(10-len(row))/2.,y) for y,row in enumerate(("qwertyuiop","asdfghjkl","zxcvbnm")) for x,c in enumerate(row)}
    groups=[set() for i in range(26*26)]
    for line in source.read_text(encoding='utf-8-sig').splitlines():
        word,keys=line.split('\t')
        if len(word)<3: continue
        for k in keys.split():
            if not 5<=len(k)<=24: continue
            arc=sum(math.dist(xy[a],xy[b]) for a,b in zip(k,k[1:]))
            if arc<2: continue
            groups[26*(ord(k[0])-97)+ord(k[-1])-97].add((round(arc*2),k))
    raw=bytearray()
    offsets=[]
    for g in groups:
        offsets.append(len(raw))
        for length,k in sorted(g):
            raw+=bytes([min(255,length),len(k)])
            raw+=k.encode('ascii')
    offsets.append(len(raw))
    packed=struct.pack('<4s677I',b'PGS1',*offsets)+raw
    print(sum(map(len,groups)),'spellings',len(packed),'bytes')
    return zlib.compress(packed,9)

if __name__=='__main__':
    write('PathData',build(Path(sys.argv[1])),'From meltype_dict.zip via build_paths.py. See THIRD_PARTY_NOTICES.md.')
