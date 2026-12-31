# SPDX-License-Identifier: GPL-3.0-or-later
"""Learn a tiny candidate scorer from local, synthetic RankDataset features.
Training inputs are fixed-width numeric rows. Never consume text or device logs.
"""
import argparse, hashlib, json, os, random, struct, time
from pathlib import Path

os.environ.setdefault('CUBLAS_WORKSPACE_CONFIG',':4096:8')
os.environ.setdefault('OMP_NUM_THREADS','3')
os.environ.setdefault('OPENBLAS_NUM_THREADS','1')
import numpy as np
import torch
from torch import nn

SEED=447103
def digest(path):
    with path.open('rb') as f:
        return hashlib.file_digest(f,'sha256').hexdigest()

def log(out,**fields):
    line=json.dumps(fields,ensure_ascii=True)
    with (out/'training.jsonl').open('a',encoding='utf8') as stream:
        print(line,file=stream)
    print(line,flush=True)

def export(net,mean,scale):
    data=bytearray({212:b'PRKB',156:b'PRKA',88:b'PRK9',116:b'PRK8',84:b'PRK7',76:b'PRK6',72:b'PRK5',96:b'PRK4',80:b'PRK3',60:b'PRK2',44:b'PRK1'}[mean.numel()])
    for x in (mean,scale,*net.parameters()):
        data.extend(x.detach().cpu().numpy().astype('<f4').tobytes())
    return data

def main():
    p=argparse.ArgumentParser()
    p.add_argument('--source',type=Path,required=True)
    p.add_argument('--output',type=Path,required=True)
    p.add_argument('--scratch',type=Path,required=True)
    p.add_argument('--parts',type=int,default=24)
    p.add_argument('--epochs',type=int,default=30)
    p.add_argument('--device',choices=['cuda','cpu'],default='cuda')
    p.add_argument('--resume',action='store_true')
    p.add_argument('--wide',action='store_true')
    p.add_argument('--combined',action='store_true')
    p.add_argument('--reserve',action='store_true',help='train on post-ranking hard negatives')
    p.add_argument('--gesture',action='store_true',help='learn from synthetic swipe geometry only')
    p.add_argument('--numbers',action='store_true',help='rank constrained number-row candidates')
    p.add_argument('--competing',action='store_true',help='compare gaps with the actual earlier readings')
    p.add_argument('--omissions',action='store_true',help='reevaluate gaps after all existing predictions')
    p.add_argument('--brief',action='store_true',help='rank short trajectory hypotheses')
    p.add_argument('--rivals',action='store_true',help='compare sideways slips against existing choices')
    p.add_argument('--drift',action='store_true',help='rank consistent sideways slips')
    a=p.parse_args()
    if sum((a.competing,a.omissions,a.brief,a.rivals,a.drift,a.numbers,a.gesture,a.combined,a.reserve,a.wide))>1: p.error('pick one scorer')
    if not 4<=a.parts<=64 or not 1<=a.epochs<=100: raise ValueError('configuration')
    torch.set_num_threads(3)
    torch.set_num_interop_threads(1)
    torch.use_deterministic_algorithms(True)
    random.seed(SEED)
    torch.manual_seed(SEED)
    np.random.seed(SEED)
    start=time.monotonic()
    files=[a.source/f'part{i}.bin' for i in range(a.parts)]
    inputs=212 if a.competing else 156 if a.omissions else 88 if a.brief else 116 if a.rivals else 84 if a.drift else 76 if a.numbers else 72 if a.gesture else 96 if a.reserve else 80 if a.combined else 60 if a.wide else 44
    width=inputs+4
    if any(path.stat().st_size%(width*4) for path in files): raise ValueError('incomplete')
    hashes={path.name:digest(path) for path in files}
    data=np.empty((sum(path.stat().st_size//(width*4) for path in files),width),dtype=np.float32)
    at=0
    for path in files:
        block=np.fromfile(path,dtype='>f4').reshape(-1,width)
        data[at:at+len(block)]=block
        at+=len(block)
    del block
    if not np.isfinite(data).all() or not np.isin(data[:,0],[0,1]).all(): raise ValueError('invalid')
    a.output.mkdir(parents=True,exist_ok=True)
    a.scratch.mkdir(parents=True,exist_ok=True)
    if not a.resume and ((a.scratch/'last.pt').exists() or (a.output/'rank.bin').exists()):
        raise FileExistsError('use a new output')
    cut=sum(path.stat().st_size//(width*4) for path in files[:-2])
    arr=torch.as_tensor(data,dtype=torch.float32,device=a.device)
    y=arr[:,0].contiguous()
    kind=arr[:,1].long()
    x=arr[:,4:].contiguous()
    mean=x[:cut].mean(dim=0)
    scale=1/x[:cut].std(dim=0).clamp_min(.1)
    # x is a contiguous copy of the non-contiguous slice, distinct from
    # the raw examples needed by the parity file. Avoid two large temporaries.
    if x.data_ptr()==arr[:,4:].data_ptr(): x=x.clone()
    x.sub_(mean).mul_(scale).clamp_(-8,8)
    # Incorrect suggestions for a valid compound and a prefix cost more.
    w=1+(kind==10).float()*4+(kind==9).float()*2
    if a.competing: w=w+.5*(kind==30).float()
    if a.omissions: w=w+.5*(kind==30).float()
    if a.brief: w=1+(kind==11).float()*1.5
    if a.rivals: w=w*(1+2*((kind>=12)&(y==0)).float())
    if a.numbers: w=1+(kind>=10).float()*4
    net=nn.Sequential(nn.Linear(inputs,48),nn.ReLU(),nn.Linear(48,16),nn.ReLU(),nn.Linear(16,1)).to(a.device)
    optim=torch.optim.AdamW(net.parameters(),lr=.004,weight_decay=.002)
    sched=torch.optim.lr_scheduler.CosineAnnealingLR(optim,a.epochs,eta_min=.00028)
    best=float('inf')
    begin=0
    gen=torch.Generator(device=a.device).manual_seed(SEED)
    if a.resume:
        state=torch.load(a.scratch/'last.pt',map_location='cpu',weights_only=True)
        assert state['input']==hashes and state['epochs']==a.epochs
        net.load_state_dict(state['net'])
        optim.load_state_dict(state['optim'])
        sched.load_state_dict(state['sched'])
        gen.set_state(state['rng'])
        best,begin=state['best'],state['step']
    log(a.output,seed=SEED,epochs=a.epochs,device=a.device,torch=str(torch.__version__),
        train=cut,validation=len(arr)-cut,parts=hashes,parameters=sum(t.numel() for t in net.parameters()))
    for epoch in range(begin,a.epochs):
        net.train()
        for ix in torch.randperm(cut,device=a.device,generator=gen).split(4096):
            pred=net(x[ix]).flatten()
            loss=nn.functional.binary_cross_entropy_with_logits(pred,y[ix],weight=w[ix])
            optim.zero_grad(set_to_none=True)
            loss.backward()
            optim.step()
        sched.step()
        net.eval()
        with torch.inference_mode():
            val=net(x[cut:]).flatten()
            target=y[cut:]
            criterion=nn.functional.binary_cross_entropy_with_logits(val,target,weight=w[cut:]).item()
            chosen=val>=0
            hits=((target>0)&chosen).sum().item()
            precision=hits/max(1,chosen.sum().item())
            recall=hits/max(1,target.sum().item())
        if criterion<best:
            best=criterion
            payload=export(net,mean,scale)
            (a.output/'rank.bin').write_bytes(payload)
            torch.save(dict(net=net.state_dict(),mean=mean,scale=scale,epoch=epoch+1),a.scratch/'best.pt')
            example=torch.cat([arr[cut:cut+128,4:],val[:128,None]],dim=1)
            (a.output/'parity.bin').write_bytes(example.detach().cpu().numpy().astype('<f4').tobytes())
        state=dict(net=net.state_dict(),optim=optim.state_dict(),sched=sched.state_dict(),rng=gen.get_state(),
                   input=hashes,step=epoch+1,epochs=a.epochs,best=best)
        torch.save(state,a.scratch/'next.pt')
        (a.scratch/'next.pt').replace(a.scratch/'last.pt')
        log(a.output,epoch=epoch+1,elapsed=round(time.monotonic()-start,3),
            validation_loss=criterion,precision=precision,recall=recall)
    for name in ('best.pt','last.pt'):
        (a.output/name).write_bytes((a.scratch/name).read_bytes())
    log(a.output,done=True,best=best,sha256=digest(a.output/'rank.bin'),
        bytes=(a.output/'rank.bin').stat().st_size)

if __name__=='__main__':
    main()
