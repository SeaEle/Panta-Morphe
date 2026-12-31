# SPDX-License-Identifier: GPL-3.0-or-later
"""Train a small character edit network on the bundled Japanese readings only.

Separate clean readings before augmenting them. Input TSV is from TrainingWords.
No user data, pretrained weights, runtime Torch library or device access.
"""
from pathlib import Path
import argparse, base64, hashlib, json, random, string, struct, time
import torch
import numpy as np
from torch import nn
from torch.nn import functional as F

ALPHABET = string.ascii_lowercase + "1234567890"
TOP = "qwertyuiop"
BOS, EOS, PAD, EMPTY = 36, 37, 38, 26
ROWS = ("qwertyuiop", "asdfghjkl", "zxcvbnm")
XY = {c:(i+(0,.25,.75)[j], j) for j,row in enumerate(ROWS) for i,c in enumerate(row)}
NEAR = {a: [b for b,(x,y) in XY.items() if b != a and abs(y-v)<=1
            and abs(x-u) <= (1 if v==y else .76)] for a,(u,v) in XY.items()}
SEED = 381132
WIDTH = 56
KERNELS = [5,3,3,3]

def split(path):
    sets = [[],[],[]]
    for line in path.read_text(encoding="utf-8-sig").splitlines():
        kana,keystring = line.split("\t")
        index = int.from_bytes(hashlib.sha256(kana.encode()).digest()[:4], "little") % 100
        rows = sets[0 if index<90 else 1 if index<95 else 2]
        rows.append((kana,keystring.split()))
    return sets

def noisy(word,r,force=None):
    # For each observed key: the clean key (or deletion) and an optional missing key before it.
    n = len(word)
    ops = r.choices([0,1,2,3,4],[17,41,26,12,4])[0] if force is None else force
    ops = min(ops,max(1,n//3))
    used = set()
    labels = [[c,c,None] for c in word] + [[None,None,None]]
    shift = r.choice([-1,1]) if r.random()<.11 else 0
    for i in r.sample(range(n),n):
        if ops==0: break
        if i in used: continue
        c=word[i]
        f=r.random()
        if shift:
            row=next(row for row in ROWS if c in row)
            x=row.index(c)+shift
            if not 0<=x<len(row): continue
            labels[i][0]=row[x]
        elif f<.25 and i+1 not in used and i-1 not in used:
            labels[i][0]=None
            labels[i+1][2]=c
        elif f<.38 and i+1<n and i+1 not in used and word[i+1]!=c:
            labels[i][0],labels[i+1][0]=word[i+1],c
            used.add(i+1)
        elif f<.51:
            labels[i][0]=c+(c if r.random()<.55 else r.choice(NEAR[c]))
        elif f<.71 and c in TOP:
            p=min(9,max(0,TOP.index(c)+r.choice([0,0,0,-1,1])))
            labels[i][0]=ALPHABET[26+p]
        else:
            labels[i][0]=r.choice(NEAR[c])
        used.add(i)
        ops-=1
    seq,edits,gaps=[BOS],[-100],[-100]
    for actual,true,missing in labels:
        if actual is None and true is not None: continue
        seq.append(ALPHABET.index(actual[0]) if actual else EOS)
        edits.append(ALPHABET.index(true) if true else -100)
        gaps.append(ALPHABET.index(missing) if missing else EMPTY)
        if actual and len(actual)==2:
            seq.append(ALPHABET.index(actual[1]))
            gaps.append(EMPTY)
            edits.append(EMPTY)
    return seq,edits,gaps

def dataset(words,n,r):
    items=[]
    for _ in range(n):
        src=r.choice(r.choice(words)[1])
        items.append(noisy(src,r))
    # Group similar lengths. Each batch is independently shuffled at the group level.
    items.sort(key=lambda x:len(x[0]))
    batches=[]
    for start in range(0,n,384):
        group=items[start:start+384]
        w=len(group[-1][0])
        packed=np.full((3,len(group),w),-100,np.int64)
        packed[0,:,:]=PAD
        for i,s in enumerate(group): packed[:,i,:len(s[0])]=s
        batches.append(torch.from_numpy(packed))
    r.shuffle(batches)
    return batches

class Network(nn.Module):
    def __init__(self):
        super().__init__()
        self.embed=nn.Embedding(39,20,padding_idx=PAD)
        self.layers=nn.ModuleList(nn.Conv1d(WIDTH if i else 20,WIDTH,k,padding=k//2)
                                  for i,k in enumerate(KERNELS))
        self.readout=nn.Conv1d(WIDTH,54,1)

    def forward(self,x):
        mask=(x!=PAD).unsqueeze(1)
        h=self.embed(x).transpose(1,2)
        for i,layer in enumerate(self.layers):
            z=F.relu(layer(h))
            h=(h+z if i in (1,3) else z)*mask
        return self.readout(h).transpose(1,2).contiguous()

def loss(scores,x,e,g):
    a=F.cross_entropy(scores[:,:,:27].transpose(1,2),e,reduction="none")
    b=F.cross_entropy(scores[:,:,27:].transpose(1,2),g,reduction="none")
    return ((a*torch.where(x==e,.55,1.)+b*torch.where(g==EMPTY,.40,1.)).sum()/(g!=-100).sum())

@torch.no_grad()
def evaluate(net,val):
    net.eval()
    count,total,right,clean,clean_good,edits,found=0,0,0,0,0,0,0
    for x,e,g in val:
        z=net(x)
        total+=len(x)*loss(z,x,e,g).item()
        z[:,:,27+EMPTY]-=np.log(.40)
        z.scatter_add_(2,x.clamp(max=25).unsqueeze(2),((x<26)*float(-np.log(.55))).unsqueeze(2))
        edit=z[:,:,:27].argmax(2)
        gap=z[:,:,27:].argmax(2)
        error=(((edit!=e)&(e!=-100))|((gap!=g)&(g!=-100))).any(1)
        typo=(((x!=e)&(e!=-100))|((g!=EMPTY)&(g!=-100))).any(1)
        count+=len(x)
        right+=(~error).sum().item()
        clean+=(~typo).sum().item()
        clean_good+=(~typo & ~error).sum().item()
        edits+=typo.sum().item()
        found+=(typo & ~error).sum().item()
    return dict(loss=round(total/count,5),correct=right,total=count,errors=edits,restored=found,
                clean=clean,untouched=clean_good)

def export(net,root):
    # Per-output-channel signed int8 weights. The Java runtime expands once, then uses floats.
    data=bytearray(b"PQR1")
    def matrix(t):
        a=t.detach().cpu().numpy().astype(np.float32)
        scale=np.maximum(np.max(abs(a),axis=1),1e-8)/127
        data.extend(scale.astype("<f4").tobytes())
        data.extend(np.clip(np.rint(a/scale[:,None]),-127,127).astype("i1").tobytes())
    matrix(net.embed.weight)
    for layer in [*net.layers,net.readout]:
        matrix(layer.weight.permute(0,2,1).flatten(1))
        data.extend(layer.bias.detach().numpy().astype("<f4").tobytes())
    dest=root/"romaji-v1.bin"
    dest.write_bytes(data)
    return hashlib.sha256(data).hexdigest()

def train(args):
    torch.set_num_threads(args.threads)
    torch.set_num_interop_threads(1)
    random.seed(SEED)
    np.random.seed(SEED)
    torch.manual_seed(SEED)
    root=args.root
    root.mkdir(parents=True,exist_ok=True)
    trainset,dev,test=split(root/"words.tsv")
    print("sizes",len(trainset),len(dev),len(test),"torch",torch.__version__,"threads",args.threads,flush=True)
    for name,rows in (("dev",dev),("test",test)):
        (root/(name+".tsv")).write_text("".join(k+"\t"+" ".join(v)+"\n" for k,v in rows),encoding="utf8")
    net=Network()
    opt=torch.optim.AdamW(net.parameters(),lr=.003,weight_decay=.001)
    validation=dataset(dev,6000,random.Random(SEED+100))
    best=1e10
    start=time.monotonic()
    if args.resume:
        ck=torch.load(args.resume,weights_only=True,map_location="cpu")
        net.load_state_dict(ck)
        best=evaluate(net,validation)["loss"]
    for epoch in range(args.epochs):
        for group in opt.param_groups:
            group["lr"]=args.lr*(1. if epoch<args.epochs*.65 else .45 if epoch<args.epochs*.88 else .18)
        net.train()
        batches=dataset(trainset,args.samples,random.Random(SEED+epoch+args.offset))
        for x,e,g in batches:
            opt.zero_grad(set_to_none=True)
            objective=loss(net(x),x,e,g)
            objective.backward()
            torch.nn.utils.clip_grad_norm_(net.parameters(),1.)
            opt.step()
        metrics=evaluate(net,validation)
        if metrics["loss"]<best:
            best=metrics["loss"]
            torch.save(net.state_dict(),root/"best.pt")
            metrics["sha256"]=export(net,root)
        print(json.dumps(dict(epoch=epoch+1,seconds=round(time.monotonic()-start,1),**metrics)),flush=True)
    print("done",flush=True)

if __name__=="__main__":
    p=argparse.ArgumentParser()
    p.add_argument("--root",type=Path,default=Path("local-build/model"))
    p.add_argument("--threads",type=int,default=4)
    p.add_argument("--samples",type=int,default=85000)
    p.add_argument("--epochs",type=int,default=16)
    p.add_argument("--lr",type=float,default=.003)
    p.add_argument("--resume",type=Path)
    p.add_argument("--offset",type=int,default=0)
    train(p.parse_args())
