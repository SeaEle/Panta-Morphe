# SPDX-License-Identifier: GPL-3.0-or-later
"""Freeze a separate, predeclared test schedule. Never use to tune the model.
The reading split is shared with v1. All corruption draws, key variants,
geometry and the combined-word control are specific to this evaluation.
"""
from pathlib import Path
import hashlib, math, re, random, sys, collections
SEED=202612290026
N=1800
RNG=random.Random(SEED)
LETTERS={c:(i+offset,j) for j,(row,offset) in enumerate(
        (("qwertyuiop",0),("asdfghjkl",.25),("zxcvbnm",.75))) for i,c in enumerate(row)}
NEAR={a:[b for b in LETTERS if a!=b and math.dist(LETTERS[a],LETTERS[b])<=1.29] for a in LETTERS}
TOP=dict(zip('qwertyuiop','1234567890'))
def fingerprint(data): return hashlib.sha256(data).hexdigest()
def corrupt(k,kind):
    b=list(k)
    if kind in ('clean','compound','clean-taps'): return k
    if kind=='prefix': return k[:-RNG.randint(1,min(len(k)-4,4))]
    if kind in ('missing','mixed','two-missing'):
        b.pop(RNG.randrange(len(b)))
        if kind=='two-missing': b.pop(RNG.randrange(len(b)))
    if kind in ('neighbor','two-neighbors','three-neighbors','mixed'):
        count={'two-neighbors':2,'three-neighbors':3}.get(kind,1)
        for pos in RNG.sample(range(len(b)),count): b[pos]=RNG.choice(NEAR[b[pos]])
    if kind=='repeat':
        pos=RNG.randrange(len(b))
        b.insert(pos,b[pos])
    if kind=='swap':
        valid=[i for i in range(len(k)-1) if k[i]!=k[i+1]]
        if not valid: return
        j=RNG.choice(valid)
        b[j],b[j+1]=b[j+1],b[j]
    if kind=='digit':
        cols=[i for i,c in enumerate(b) if c in TOP]
        if not cols: return
        pos=RNG.choice(cols)
        b[pos]=TOP[b[pos]]
    return ''.join(b)

def main():
    source,dest=map(Path,sys.argv[1:])
    assert fingerprint(source.read_bytes())=='eb82291de1f9cb3f5313dccc53c06364042d053554227fba91b5eb51ff20d2ef'
    readings=[]
    for line in source.read_text(encoding='utf-8-sig').splitlines():
        word,spelling=line.split('\t')
        assert int.from_bytes(hashlib.sha256(word.encode()).digest()[:4],'little')%100>=95
        variants=[k for k in spelling.split() if re.fullmatch('[a-z]{6,16}',k)]
        if len(word)>=4 and variants: readings.append((word,variants))
    assert len({w for w,k in readings})==len(readings)
    rows=[]
    for kind in ('neighbor','missing','mixed','digit','repeat','two-neighbors','swap',
                 'two-missing','three-neighbors','clean','clean-taps','prefix','compound'):
        local=readings[:]
        RNG.shuffle(local)
        count=0
        for word,variants in local:
            k=RNG.choice(variants)
            if kind=='three-neighbors' and len(k)<9: continue
            if kind=='compound':
                other,k2=RNG.choice(readings)
                word+=other
                k+=k2[0]
            typed=corrupt(k,kind)
            if typed is None: continue
            rows.append('\t'.join((kind,word,k,typed)))
            count+=1
            if count==N: break
        assert count==N,(kind,count)
    data=('\n'.join(rows)+'\n').encode('utf8')
    if dest.exists() and dest.read_bytes()!=data: raise ValueError("evaluation already frozen")
    dest.write_bytes(data)
    print(fingerprint(data),len(rows))
if __name__=='__main__': main()
