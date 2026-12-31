# SPDX-License-Identifier: GPL-3.0-or-later
"""Train a two-letter gap specialist. Ordinary PQR2 layers, different targets.
Both heads classify missing letters BEFORE the current key (or before EOS).
No user examples. The partition is fixed by clean reading before augmentation.
"""
from pathlib import Path
import argparse, hashlib, json, math, os, time
import numpy as np
import torch
from torch.nn import functional as F
from train_gpu import Residual, encode, atomic
from train_edits import split, BOS, EOS, PAD, EMPTY, NEAR

MAX=22
SIZE=MAX+2
SHA='23d120a0c640041a8ae2d7d66425bb96037c4a74a38f6b7b922eff41d3adcb9f'

class Source:
    def __init__(self,rows,device):
        words=[]
        for _,spellings in rows:
            keys=[s for s in spellings if 5<=len(s)<=MAX and s.isascii() and s.isalpha() and s.islower()]
            if keys:words.append((keys[0],keys[-1]))
        raw=np.full((len(words),2,MAX+2),PAD,np.int64)
        lens=np.zeros((len(words),2),np.int64)
        for i,pair in enumerate(words):
            for j,s in enumerate(pair):
                raw[i,j,:len(s)]=np.frombuffer(s.encode(),np.uint8)-97
                lens[i,j]=len(s)
        data=np.empty((39,60),np.int64)
        for i in range(39):
            if i>=26:data[i]=i;continue
            v=[ord(c)-97 for c in NEAR[chr(97+i)]]
            data[i]=np.resize(np.asarray(v,np.int64),60)
        self.device=device
        self.keys=torch.as_tensor(raw,device=device)
        self.lengths=torch.as_tensor(lens,device=device)
        self.near=torch.as_tensor(data,device=device)
        self.pos=torch.arange(SIZE,device=device)[None,:]

    @torch.no_grad()
    def generate(self,batch,rng):
        z=torch.rand((10,batch,1),device=self.device,generator=rng)
        idx=(z[0,:,0]*len(self.keys)).long()
        variant=(z[1,:,0]*2).long()
        k=self.keys[idx,variant]
        n=self.lengths[idx,variant,None]
        p=z[2]
        # Hard negatives contain abbreviated prefixes, transpositions, and
        # one or two neighbours. They are NOT labelled as omitted keys.
        # 39% adjacent deletions, 23% single deletions, 38% no deletions.
        drop=(p<.62).long()+((p<.39)&(n>=7)).long()
        gap=(z[3]*(n-drop+1)).long()
        kept=n-drop
        prefix=(p>=.62)&(p<.73)&(n>6)
        length=kept-torch.where(prefix,1+(z[4]*torch.minimum(n-5,n.new_full((),4))).long(),0)
        # Kept indices before adding BOS. Map a transpose into the source,
        # maintaining the true gap even when a neighbouring letter changes.
        j=self.pos-1
        at=(z[5]*(length-1)).long()
        trans=(p>=.73)&(p<.81)
        order=j+torch.where(trans,(j==at).long()-(j==at+1).long(),0)
        src=(order+torch.where(order>=gap,drop,0)).clamp(0,MAX-1)
        x=k.gather(1,src)
        flip=(p>=.81)&(p<.925) | (p<.62)&(z[4]<.19)
        noise=flip & (j==(z[6]*length).long())
        noise=noise | ((p>=.81)&(p<.855)&(j==(z[7]*length).long()))
        x=torch.where(noise,self.near[x,(z[8]*60).long()],x)
        x=torch.where(j<0,BOS,torch.where(j<length,x,torch.where(j==length,EOS,PAD)))
        valid=(j>=0)&(j<=length)
        letter=k.gather(1,gap)
        second=k.gather(1,gap+1)
        a=torch.where(valid,torch.where((j==gap)&(drop>0),letter,EMPTY),-100)
        b=torch.where(valid,torch.where((j==gap)&(drop>1),second,EMPTY),-100)
        return x,a,b

def loss(logits,a,b):
    z=F.cross_entropy(logits.float().reshape(-1,27),torch.stack((a,b),dim=-1).reshape(-1),reduction='none').view(*a.shape,2)
    score=z[:,:,0]*torch.where(a==EMPTY,.35,1.)+z[:,:,1]*torch.where(b==EMPTY,.27,1.15)
    return score.sum()/(a!=-100).sum()

@torch.no_grad()
def evaluate(net,validation):
    net.eval()
    accum=[]
    for x,a,b in validation:
        logits=net(x).float()
        # Decode a single event over all positions. Exact gap, length and
        # letter(s) have to match, including for double deletions.
        z=logits.view(*a.shape,2,27)
        values,ids=z[:,:,:,:26].max(-1)
        score=values-z[:,:,:,26]
        valid=a!=-100
        pairs=score.sum(2).masked_fill(~valid,-1e5)
        singles=score[:,:,0].masked_fill(~valid,-1e5)
        best,ix=torch.stack((singles,pairs),2).flatten(1).max(1)
        where=ix//2
        active=best>0
        double=ix%2==1
        j=torch.arange(SIZE,device=x.device)[None,:]
        first=torch.where((j==where[:,None])&active[:,None],ids[:,:,0],EMPTY)
        second=torch.where((j==where[:,None])&(active&double)[:,None],ids[:,:,1],EMPTY)
        correct=(((first==a)&(second==b))|~valid).all(1)
        two=(b.lt(26)&valid).any(1)
        one=(a.lt(26)&valid).any(1)&~two
        none=~(two|one)
        accum.append(torch.stack((loss(logits,a,b),two.sum(),(two&correct).sum(),one.sum(),(one&correct).sum(),none.sum(),(none&active).sum())))
    items=torch.stack(accum).sum(0).cpu().tolist()
    return dict(loss=items[0]/len(validation),valid_double=int(items[1]),correct_double=int(items[2]),
                valid_single=int(items[3]),correct_single=int(items[4]),no_gap=int(items[5]),false_signal=int(items[6]))

def train(a):
    if a.device=='cuda':
        import psutil
        process=psutil.Process()
        if hasattr(process,'cpu_affinity'):
            cores=process.cpu_affinity()
            if len(cores)>=6:process.cpu_affinity(cores[:4])
    torch.set_num_threads(2)
    torch.set_num_interop_threads(1)
    device=a.device
    if device=='cuda':
        if not torch.cuda.is_available():raise RuntimeError("CUDA is required for this run")
        torch.cuda.set_per_process_memory_fraction(.21)
        torch.backends.cudnn.allow_tf32=True
        torch.backends.cuda.matmul.allow_tf32=True
    torch.manual_seed(a.seed)
    if hashlib.sha256(a.words.read_bytes()).hexdigest()!=SHA:raise ValueError("unexpected source")
    trainset,dev,test=split(a.words)
    assert (len(trainset),len(dev),len(test))==(139704,7803,7719)
    assert not {s for s,_ in trainset}.intersection(s for s,_ in dev+test)
    pop=Source(trainset,device)
    val=Source(dev,device)
    rng=torch.Generator(device=device).manual_seed(4401597)
    validation=[val.generate(768,rng) for _ in range(16)]
    net=Residual(a.width).to(device)
    opt=torch.optim.AdamW(net.parameters(),lr=a.lr,weight_decay=.013,fused=device=='cuda')
    a.output.mkdir(exist_ok=True,parents=True)
    a.scratch.mkdir(exist_ok=True,parents=True)
    if not a.resume and (a.scratch/'events.jsonl').exists():raise FileExistsError("choose fresh output")
    def publish(name):atomic(a.output/name,(a.scratch/name).read_bytes())
    def snapshot(name,state):
        tmp=a.scratch/(name+'.next')
        torch.save(state,tmp)
        tmp.replace(a.scratch/name)
    def report(**msg):
        text=json.dumps(msg,ensure_ascii=True)
        with (a.scratch/'events.jsonl').open('a',encoding='ascii') as f: print(text,file=f)
        print(text,flush=True)
    config=dict(seed=a.seed,width=a.width,batch=a.batch,steps=a.steps,epochs=a.epochs,lr=a.lr,source=SHA)
    best=1e8
    begin=0
    if a.resume:
        save=torch.load(a.scratch/'last.pt',map_location=device,weights_only=True)
        assert save['cfg']==config
        net.load_state_dict(save['net'])
        opt.load_state_dict(save['opt'])
        begin=save['epoch']
        best=save['best']
    report(device=torch.cuda.get_device_name() if device=='cuda' else 'cpu',torch=str(torch.__version__),
           train=len(pop.keys),dev=len(val.keys),cfg=config,begin=begin)
    start=time.monotonic()
    for epoch in range(begin+1,a.epochs+1):
        rng=torch.Generator(device=device).manual_seed(a.seed+epoch*35171)
        net.train()
        for j in range(a.steps):
            step=(epoch-1)*a.steps+j
            f=step/(a.steps*a.epochs)
            lr=a.lr*min(1.,.06+f*28)*(.04+.96*(1+math.cos(math.pi*f))/2)
            for g in opt.param_groups:g['lr']=lr
            x,y,z=pop.generate(a.batch,rng)
            opt.zero_grad(set_to_none=True)
            with torch.autocast('cuda',dtype=torch.bfloat16,enabled=device=='cuda'):
                lossval=loss(net(x),y,z)
            lossval.backward()
            torch.nn.utils.clip_grad_norm_(net.parameters(),1.5)
            opt.step()
        metrics=evaluate(net,validation)
        if not math.isfinite(metrics['loss']):raise RuntimeError("invalid evaluation")
        if metrics['loss']<best:
            best=metrics['loss']
            raw=encode(net)
            atomic(a.scratch/'pair.bin',raw)
            snapshot('best.pt',dict(net=net.state_dict(),width=a.width,epoch=epoch))
            metrics.update(bytes=len(raw),sha256=hashlib.sha256(raw).hexdigest())
            if epoch%10==0 or epoch in (1,5):atomic(a.output/'preview.bin',raw)
        report(epoch=epoch,examples=epoch*a.steps*a.batch,seconds=round(time.monotonic()-start,2),
               peak_bytes=torch.cuda.max_memory_allocated() if device=='cuda' else 0,**metrics)
        if epoch%5==0 or epoch==a.epochs:
            snapshot('last.pt',dict(net=net.state_dict(),opt=opt.state_dict(),epoch=epoch,best=best,cfg=config))
            atomic(a.output/'progress.jsonl',(a.scratch/'events.jsonl').read_bytes())
            if epoch%20==0:
                for key in ('best.pt','last.pt','pair.bin'):publish(key)
    report(done=True,best=best,sha256=hashlib.sha256((a.scratch/'pair.bin').read_bytes()).hexdigest())
    for key in ('best.pt','last.pt','pair.bin','events.jsonl'):publish(key)

if __name__=='__main__':
    p=argparse.ArgumentParser()
    for k in ('words','output','scratch'):p.add_argument('--'+k,type=Path,required=True)
    p.add_argument('--width',type=int,choices=(96,128,160,224,320,384),default=160)
    p.add_argument('--batch',type=int,default=1024)
    p.add_argument('--epochs',type=int,default=100)
    p.add_argument('--steps',type=int,default=192)
    p.add_argument('--lr',type=float,default=.0025)
    p.add_argument('--seed',type=int,default=658101)
    p.add_argument('--device',choices=('cuda','cpu'),default='cuda')
    p.add_argument('--resume',action='store_true')
    train(p.parse_args())
