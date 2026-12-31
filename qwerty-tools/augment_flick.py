# SPDX-License-Identifier: GPL-3.0-or-later
"""Create additional hard ranking pairs from dictionary and productive forms only.
Run after flick_sets.py. Hold out the entire labelled 47-prefecture task here.
"""
from pathlib import Path
import random,sys,hashlib,collections,re
from flick_sets import edit,split,entries
from dialect_forms import expand,generated

def build(root,spoken=False):
    old,added=expand()
    blocked=old|added
    for part in ('dev','test'):
        blocked.update(r.split('\t')[3] for r in (root/(part+'.tsv')).read_text('utf8').splitlines())
    rng=random.Random(923823)
    rows=[]
    used=set()
    def add(lang,mode,raw,word):
        if raw==word or len(raw)<3 or word in blocked or (raw,word) in used:return
        assert split(word)=='train'
        used.add((raw,word))
        rows.append((lang,mode,raw,word))
    for line in (root/'train.tsv').read_text('utf8').splitlines():
        add(*line.split('\t'))
    print('unique original',len(rows))
    def mutate(word,ja,mode):
        if mode=='double':
            mid=edit(word,rng.choice(['direction','adjacent','missing']),ja,rng)
            if mid==word:return
            raw=edit(mid,rng.choice(['swap','direction','duplicate','adjacent']),ja,rng)
            if mid==raw:return
        else:
            raw=edit(word,mode,ja,rng)
        add('ja' if ja else 'en',mode,raw,word)
    modes=['direction','adjacent','swap','missing','duplicate','two_missing','shift','extra','number','double','modifier']
    for ja in [True,False]:
        pool=[k for k in sorted(entries(ja)) if 4<=len(k)<=14 and k not in blocked and split(k)=='train']
        for _ in range((14000 if ja else 10000) if spoken else (51000 if ja else 30000)):
            mutate(rng.choice(pool),ja,rng.choice(modes if ja else modes[:-1]))
    print('including uniform',len(rows))
    for word in sorted(generated()-blocked):
        if not 4<=len(word)<=14 or split(word)!='train':continue
        for mode in (rng.sample(modes,5) if spoken else modes):mutate(word,True,mode)
    if spoken:
        # Balance generated endings and isolated speech forms. Spoken items have
        # a different candidate tier. No labelled regional test expression is used.
        from build_flick import ROOT
        source=(ROOT/'RegionalExpansion.java').read_text('utf8')
        part=source.split('String[] SPOKEN={',1)[1].split('};',1)[0]
        items=set(' '.join(re.findall(r'"([^"]+)"',part)).split())-blocked
        for word in sorted(items):
            if not 3<=len(word)<=14 or split(word)!='train':continue
            for mode in modes*4:mutate(word,True,mode)
    rng.shuffle(rows)
    data=''.join('\t'.join(row)+'\n' for row in rows).encode()
    (root/('balanced.tsv' if spoken else 'augmented.tsv')).write_bytes(data)
    print('augmented',len(rows),'clean labels',len({r[-1] for r in rows}),hashlib.sha256(data).hexdigest())
    print(collections.Counter(r[1] for r in rows))
if __name__=='__main__':build(Path(sys.argv[1]),'--spoken' in sys.argv)
