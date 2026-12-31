# SPDX-License-Identifier: GPL-3.0-or-later
"""Calibrate 12-key candidate order with synthetic competition lists.
No typing history, APK or private editor text is read. The model never
changes the user's explicit choice or controls auto-commit.
"""
import sys,os,json,random,math,hashlib
from pathlib import Path
import numpy as np
import torch
from torch import nn
import torch.nn.functional as F

torch.set_num_threads(3)
torch.set_num_interop_threads(1)
torch.manual_seed(4123)
np.random.seed(4123)
torch.backends.cuda.matmul.allow_tf32=False
device='cuda' if torch.cuda.is_available() else 'cpu'
def read(p):
    data=memoryview(p.read_bytes())
    target=[]
    features=[]
    pos=0
    while pos<len(data):
        n,t=data[pos],data[pos+1];pos+=2
        assert 1<n<=40 and t<n
        target.append(t)
        features.append(np.frombuffer(data,dtype='>f4',count=n*27,offset=pos).reshape(n,27))
        pos+=n*27*4
    assert pos==len(data)
    x=np.zeros((len(target),40,27),dtype='f')
    x[:,:,0]=-1000
    for i,row in enumerate(features):x[i,:len(row)]=row
    return torch.tensor(x,device=device),torch.tensor(target,device=device)

def fit(folder,out,width,epochs=90):
    x,y=read(folder/'train.bin');dev,dy=read(folder/'dev.bin')
    model=nn.Sequential(nn.Linear(26,width),nn.ReLU(),nn.Linear(width,width//2),nn.ReLU(),
                        nn.Linear(width//2,1)).to(device)
    optim=torch.optim.AdamW(model.parameters(),lr=.006,weight_decay=.001)
    def scores(z):
        return z[:,:,0]+(model(z[:,:,1:]).squeeze(-1)).clamp(-8,8)
    def metric(s):
        # Java resolves equal scores lexically. Re-evaluate in the actual decoder.
        pos=s.gather(1,dy[:,None])
        ranks=(s>pos).sum(1)
        return [int((ranks<k).sum().item()) for k in [1,4]]+[float(F.cross_entropy(s,dy).item())]
    print('device',device,'width',width,'train',len(y),'validation',len(dy),'baseline',metric(dev[:,:,0]),flush=True)
    info=[]
    best=10**6
    for epoch in range(epochs):
        for g in optim.param_groups:g['lr']=.005*(.15+.85*math.cos(.5*math.pi*epoch/epochs)**2)
        for idx in torch.randperm(x.shape[0],device=device).split(768):
            optim.zero_grad(set_to_none=True)
            z=x[idx];gold=y[idx]
            s=scores(z)
            loss=F.cross_entropy(s,gold)+.0005*torch.square(s-z[:,:,0]).mean()
            loss.backward()
            torch.nn.utils.clip_grad_norm_(model.parameters(),1.)
            optim.step()
        with torch.no_grad():
            one,four,ce=metric(scores(dev))
            info.append([epoch,one,four,ce])
            if ce<best:
                best=ce
                w=[dict(weight=m.weight.cpu().numpy().tolist(),bias=m.bias.cpu().numpy().tolist())
                    for m in model if isinstance(m,nn.Linear)]
                payload=dict(width=width,train=len(y),dev=len(dy),epoch=epoch,loss=ce,top1=one,top4=four,layers=w)
                (out/f'rank{width}.json').write_text(json.dumps(payload,ensure_ascii=False),encoding='utf8')
            if epoch%15==0:print(epoch,one,four,ce,flush=True)
    (out/f'learning{width}.json').write_text(json.dumps(info),encoding='utf8')
    p=out/f'rank{width}.json'
    print(p.name,hashlib.sha256(p.read_bytes()).hexdigest(),best,flush=True)
if __name__=='__main__':
    f,o=map(Path,sys.argv[1:3]);o.mkdir(exist_ok=True,parents=True)
    for width in [12,32,64]:fit(f,o,width)
