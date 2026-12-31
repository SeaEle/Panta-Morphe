# SPDX-License-Identifier: GPL-3.0-or-later
"""Additional examples from train-only keys. No device or candidate logs."""
from train_edits import ALPHABET, NEAR, TOP, BOS, EOS, EMPTY, noisy
import torch
from torch.nn import functional as F

def confusables(rows):
    # Pair two *legitimate* readings differing by a single adjacent key or
    # omission. The observed, valid word is its own target, in both directions.
    words={x for variants in rows for x in variants}
    pool=set()
    for x in sorted(words):
        for j,c in enumerate(x):
            for a in ('',*NEAR[c]):
                y=x[:j]+a+x[j+1:]
                if y in words:
                    pool.add(x)
                    pool.add(y)
                    break
            if x in pool: break
    return sorted(pool)

def sample(rows,negatives,r,baseline):
    f=r.random()
    if f<.69: return baseline(r.choice(r.choice(rows)),r)
    if f<.775: return noisy(r.choice(negatives),r,0)
    x=r.choice(r.choice(rows))
    if f<.835:
        # In-progress compositions and grammatical continuations are not errors.
        if r.random()<.45: x=x[:r.randrange(3,len(x))]
        else: x=(x+r.choice(('ha','ga','wo','ni','de','mo','to','no','kara','desu','da','ne','yo','tte')))[:24]
        return noisy(x,r,0)
    if f<.87:
        # Train on sequences crossing word boundaries. Do not read the held-out
        # set to select pairs or use frequency information from held-out words.
        x=(x+r.choice(r.choice(rows)))[:24]
        return baseline(x,r)
    # Two small adjacent aiming errors often have a correlated direction.
    # Include a missed key plus a digit-row slip and two non-consecutive gaps.
    n=len(x)
    order=r.sample(range(n),n)
    count=2 if n>6 and f>.959 else 1
    omitted=set()
    for j in order:
        if j-1 not in omitted and j+1 not in omitted: omitted.add(j)
        if len(omitted)==count: break
    left=[j for j in order if j not in omitted]
    digit=[j for j in left if x[j] in TOP]
    near=set(left[:2 if n>=8 and f<.915 else 1])
    to_num=digit[0] if digit and .915<=f<.944 else -1
    if to_num>=0: near={to_num}
    if count==2 and r.random()<.65: near=set()
    gap=EMPTY
    a,b,c=[BOS],[-100],[-100]
    dx=r.choice((-1,1))
    for i,ch in enumerate(x):
        orig=ALPHABET.index(ch)
        if i in omitted:
            gap=orig
            continue
        obs=orig
        if i==to_num: obs=26+TOP.index(ch)
        elif i in near:
            col=TOP.find(ch)
            if col>=0 and 0<=col+dx<10 and r.random()<.6: obs=ALPHABET.index(TOP[col+dx])
            else: obs=ALPHABET.index(r.choice(NEAR[ch]))
        a.append(obs)
        b.append(orig)
        c.append(gap)
        gap=EMPTY
    return a+[EOS],b+[-100],c+[gap]

def soft_loss(logits,teacher,e,g,temp=1.7):
    # Soft targets for the two separate heads. The masked EOS still carries a
    # real gap label. Padding and the BOS symbol never contribute.
    z=logits.reshape(*e.shape,2,27)
    t=teacher.reshape(*e.shape,2,27)
    keep=torch.stack((e!=-100,g!=-100),-1)
    q=F.softmax(t/temp,dim=-1)
    divergence=F.kl_div(F.log_softmax(z/temp,dim=-1),q,reduction='none').sum(-1)
    return temp*temp*(divergence*keep).sum()/(g!=-100).sum()
