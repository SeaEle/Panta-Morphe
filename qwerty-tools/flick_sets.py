# SPDX-License-Identifier: GPL-3.0-or-later
"""Create clean-word-disjoint train/dev/test cases for the keypad ranker."""
from build_flick import entries
from pathlib import Path
import hashlib, random, sys, collections, re

JA=["あいうえお","かきくけこ","さしすせそ","たちつてと","なにぬねの","はひふへほ","まみむめも","や ゆ よ","らりるれろ","","わをんー"]
EN=["","abc","def","ghi","jkl","mno","pqrs","tuv","wxyz"]
variants={}
for a,b in zip("がぎぐげござじずぜぞだぢづでどばびぶべぼゔぱぴぷぺぽぁぃぅぇぉっゃゅょゎ","かきくけこさしすせそたちつてとはひふへほうはひふへほあいうえおつやゆよわ"):
    variants[a]=b
    if b not in variants:variants[b]=a
def base(c):
    return variants[c] if c not in ''.join(JA) else c
def edit(w,mode,ja,rng):
    grid=JA if ja else EN
    n=len(w)
    indexes=list(range(n))
    rng.shuffle(indexes)
    for i in indexes:
        v=w[i];b=base(v) if ja else v
        cell=next((k for k,g in enumerate(grid) if b in g),None)
        if cell is None:continue
        d=grid[cell].index(b)
        if mode=='direction':opts=[k for k in grid[cell] if k not in (' ',b)]
        elif mode in ('adjacent','shift'):
            opts=[]
            for delta in (-3,-1,1,3):
                k=cell+delta
                if k<0 or k>=len(grid) or abs(k%3-cell%3)>1 or len(grid[k])<=d or grid[k][d]==' ':continue
                if mode=='shift' and i+1<n:
                    other=w[i+1]
                    b2=base(other) if ja else other
                    k2=next((t for t,g in enumerate(grid) if b2 in g),None)
                    if k2 is None:continue
                    d2=grid[k2].index(b2)
                    if not(0<=k2+delta<len(grid)) or abs((k2+delta)%3-k2%3)>1 or len(grid[k2+delta])<=d2 or grid[k2+delta][d2]==' ':continue
                    return w[:i]+grid[k][d]+grid[k2+delta][d2]+w[i+2:]
                opts.append(grid[k][d])
            if mode=='shift':continue
        elif mode=='modifier':opts=[variants[v]] if v in variants else []
        elif mode=='missing' and 0<i<n-1:return w[:i]+w[i+1:]
        elif mode=='two_missing' and 0<i<n-2 and n>=7:return w[:i]+w[i+2:]
        elif mode=='duplicate':return w[:i]+v+w[i:]
        elif mode=='extra':
            a=rng.choice(''.join(grid).replace(' ',''))
            return w[:i]+a+w[i:]
        elif mode=='swap' and i+1<n and v!=w[i+1]:return w[:i]+w[i+1]+v+w[i+2:]
        elif mode=='number' and 0<i<n-1:return w[:i]+str(0 if cell==10 else cell+1)+w[i+1:]
        else:continue
        if opts:return w[:i]+rng.choice(opts)+w[i+1:]
    return w

def split(w):
    h=int(hashlib.sha256(('mesh18-flick-word-'+w).encode()).hexdigest()[:12],16)%100
    return 'train' if h<80 else 'dev' if h<90 else 'test'

def make(out):
    out.mkdir(exist_ok=True,parents=True)
    regions={x for line in Path('qwerty-tools/regions.txt').read_text('utf8').splitlines() for x in line.split()[1:] if len(x)>=3}
    groups=['train','dev','test']
    data={x:[] for x in groups}
    rng=random.Random(20261229)
    for ja in [True,False]:
        d=entries(ja)
        if ja:d.update({k:3 for k in regions})
        for part in groups:
            families={k:[] for k in [1,2,3,4]}
            for w,t in sorted(d.items()):
                if 4<=len(w)<=13 and split(w)==part:families[t].append(w)
            modes=['direction','adjacent','swap','missing','duplicate','two_missing','shift','extra','number','double']
            if ja:modes+=['modifier']
            for mode in modes:
                n=2700 if part=='train' else 400
                if not ja:n=n*2//3
                if mode in ('double','direction','adjacent','missing'):n*=2
                opts=[[v for v in a if len(v)>=(7 if mode=='two_missing' else 5 if mode in ['double','shift'] else 4)] for a in families.values()]
                opts=[v for v in opts if v]
                seen=set()
                for _ in range(n*12):
                    if len(seen)>=n:break
                    words=rng.choice(opts) if rng.random()<.6 else opts[0]
                    w=rng.choice(words)
                    if mode=='double':
                        a=edit(w,rng.choice(['direction','adjacent','missing']),ja,rng)
                        if a==w:continue
                        raw=edit(a,rng.choice(['swap','direction','duplicate','adjacent']),ja,rng)
                        if a==raw:continue
                    else:raw=edit(w,mode,ja,rng)
                    if raw==w or len(raw)<3 or (raw,w) in seen:continue
                    seen.add((raw,w))
                    data[part].append(('ja' if ja else 'en',mode,raw,w))
    for part,rows in data.items():
        rng.shuffle(rows)
        encoded=''.join('\t'.join(x)+'\n' for x in rows).encode()
        (out/(part+'.tsv')).write_bytes(encoded)
        print(part,len(rows),len({r[-1] for r in rows}),hashlib.sha256(encoded).hexdigest())
    assert all(not ({r[-1] for r in data[a]} & {r[-1] for r in data[b]}) for a in groups for b in groups if a!=b)
if __name__=='__main__':make(Path(sys.argv[1]))
