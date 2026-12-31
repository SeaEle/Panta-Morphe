# SPDX-License-Identifier: GPL-3.0-or-later
"""PQR2. Train only on synthetic errors from the bundled, reading-split lexicon.
Training uses synthetic examples only. Export model and resumable checkpoints.
"""
from pathlib import Path
import argparse, concurrent.futures, hashlib, json, math, os, random, struct, time
import hard_edits
import gap_examples
import numpy as np
import torch
from torch import nn
from torch.nn import functional as F
from train_edits import split, noisy, loss, evaluate, dataset, SEED, PAD, EMPTY, ALPHABET, BOS, EOS, NEAR

EMBED=32
DEPTH=9
MAX_MODEL=1_000_000_000
TRAIN=None
NEGATIVES=None
SWAPS=0.
GAP_RATE=0.
GAP_WORDS=None

class Residual(nn.Module):
    def __init__(self,width=160):
        super().__init__()
        self.width=width
        self.embed=nn.Embedding(39,EMBED,padding_idx=PAD)
        self.layers=nn.ModuleList(nn.Conv1d(width if i else EMBED,width,3 if i else 5,
                                           padding=1 if i else 2,bias=False) for i in range(DEPTH))
        self.norm=nn.ModuleList(nn.BatchNorm1d(width) for _ in self.layers)
        self.readout=nn.Conv1d(width,54,1)

    def forward(self,x):
        h=self.embed(x).transpose(1,2)
        mask=(x!=PAD).unsqueeze(1)
        for i,(layer,norm) in enumerate(zip(self.layers,self.norm)):
            z=norm(layer(h))
            if i>0 and i%2==0: z=z+skip
            h=F.relu(z)*mask
            if i%2==0: skip=h
        return self.readout(h).transpose(1,2).contiguous()

    def folded(self):
        for layer,norm in zip(self.layers,self.norm):
            inv=norm.weight*torch.rsqrt(norm.running_var+norm.eps)
            yield layer.weight*inv[:,None,None],norm.bias-norm.running_mean*inv
        yield self.readout.weight,self.readout.bias

@torch.no_grad()
def encode(net):
    data=bytearray(struct.pack('<4sHH',b'PQR2',net.width,DEPTH))
    def matrix(t):
        a=t.detach().cpu().float().numpy()
        scale=np.maximum(np.max(abs(a),axis=1),1e-8)/127
        data.extend(scale.astype('<f4').tobytes())
        data.extend(np.clip(np.rint(a/scale[:,None]),-127,127).astype('i1').tobytes())
    matrix(net.embed.weight)
    for weight,bias in net.folded():
        matrix(weight.permute(0,2,1).flatten(1))
        data.extend(bias.detach().cpu().numpy().astype('<f4').tobytes())
    if len(data)>MAX_MODEL: raise ValueError('built-in model budget exceeded')
    return bytes(data)

# Split old hidden units into two channels, preserving the teacher at step 0.
# Input weights sum to the old value. Independent opposite perturbations
# break gradient symmetry without changing the function on duplicated inputs.
@torch.no_grad()
def widen(net, teacher):
    if net.width != 2 * teacher.width:
        raise ValueError("the starting network must have half the target width")
    def split_inputs(w):
        delta = torch.randn_like(w) * (w.std() * .12)
        return torch.cat([w * .5 + delta, w * .5 - delta], 1)
    net.embed.load_state_dict(teacher.embed.state_dict())
    for i, (dest, src) in enumerate(zip(net.layers, teacher.layers)):
        w = src.weight if i == 0 else split_inputs(src.weight)
        dest.weight.copy_(w.repeat(2, 1, 1))
        old = teacher.norm[i].state_dict()
        net.norm[i].load_state_dict({k: v.repeat(2) if v.ndim else v for k, v in old.items()})
    net.readout.weight.copy_(split_inputs(teacher.readout.weight))
    net.readout.bias.copy_(teacher.readout.bias)


def swap_example(s, r):
    # Mirror quick adjacent taps in either direction. Never transpose identical
    # letters or generate an invalid label for a duplicated character.
    choices = [i for i in range(len(s)-1) if s[i] != s[i+1]]
    x, e, g = noisy(s, r, 0)
    if choices:
        i = r.choice(choices) + 1
        x[i], x[i+1] = x[i+1], x[i]
    return x, e, g

def prepare(words,negatives,swaps=0.,gap_rate=0.):
    global TRAIN,NEGATIVES,SWAPS,GAP_RATE,GAP_WORDS
    if not 0. <= gap_rate <= .3:
        raise ValueError('invalid fraction of omission examples')
    GAP_RATE=gap_rate
    SWAPS=swaps
    NEGATIVES=negatives
    torch.set_num_threads(1)
    TRAIN=[tuple(k) for _,k in split(Path(words))[0]]
    GAP_WORDS=gap_examples.pool(TRAIN) if gap_rate else None
    if gap_rate and not GAP_WORDS:
        raise ValueError('no suitable training examples')

def targeted(s,r):
    # Extra examples for dropped keys, multiple neighbouring substitutions and
    # combinations. The independent gap head can encode one missing key per gap.
    n=len(s)
    u=r.random()
    if u<.62: return noisy(s,r)
    missing=1 if u<.87 else 0
    substitutions=0 if u<.72 else (1 if u<.87 else 2)
    if n>=7 and r.random()<.22:
        if missing: missing+=1
        elif n>=9: substitutions+=1
    indices=r.sample(range(n),n)
    omit=set()
    for i in indices:
        if len(omit)==missing: break
        if i-1 not in omit and i+1 not in omit: omit.add(i)
    flip=set(i for i in r.sample([j for j in indices if j not in omit],substitutions))
    x,e,g=[BOS],[-100],[-100]
    gap=EMPTY
    for i,c in enumerate(s):
        if i in omit:
            gap=ALPHABET.index(c)
            continue
        actual=r.choice(NEAR[c]) if i in flip else c
        x.append(ALPHABET.index(actual))
        e.append(ALPHABET.index(c))
        g.append(gap)
        gap=EMPTY
    return x+[EOS],e+[-100],g+[gap]

def make_batch(job):
    seed,count=job
    r=random.Random(seed)
    data=np.full((3,count,32),-100,np.int8)
    data[0]=PAD
    for i in range(count):
        if GAP_RATE and r.random()<GAP_RATE:
            t=gap_examples.sample(GAP_WORDS,r)
        elif SWAPS and r.random()<SWAPS:
            t=swap_example(r.choice(r.choice(TRAIN)),r)
        elif NEGATIVES:
            t=hard_edits.sample(TRAIN,NEGATIVES,r,targeted)
        else:
            t=targeted(r.choice(r.choice(TRAIN)),r)
        data[:,i,:len(t[0])]=t
    return data

def stream(pool,steps,batch,seed,depth):
    queue=[]
    for i in range(steps+depth):
        if i<steps: queue.append(pool.submit(make_batch,(seed+i,batch)))
        if i>=depth: yield queue.pop(0).result()

def atomic(path,data):
    tmp=path.with_suffix(path.suffix+'.tmp')
    tmp.write_bytes(data)
    tmp.replace(path)

def train(a):
    import psutil
    owner=psutil.Process()
    cpus=owner.cpu_affinity()
    if len(cpus)<a.workers+4: raise RuntimeError('insufficient available CPUs')
    owner.cpu_affinity(cpus[:a.workers+2])
    torch.set_num_threads(2)
    torch.set_num_interop_threads(1)
    torch.manual_seed(a.seed)
    random.seed(a.seed)
    np.random.seed(a.seed)
    trainset,dev,test=split(a.words)
    assert (len(trainset),len(dev),len(test))==(139704,7803,7719)
    sha=hashlib.sha256(a.words.read_bytes()).hexdigest()
    if sha!='23d120a0c640041a8ae2d7d66425bb96037c4a74a38f6b7b922eff41d3adcb9f':
        raise ValueError('not the expected public reading set')
    assert torch.cuda.is_available()
    torch.cuda.set_per_process_memory_fraction(.34)
    torch.backends.cudnn.allow_tf32=True
    torch.backends.cuda.matmul.allow_tf32=True
    net=Residual(a.width).cuda()
    teacher=None
    if a.teacher:
        if not a.teacher_hash or hashlib.sha256(a.teacher.read_bytes()).hexdigest()!=a.teacher_hash:
            raise ValueError("verify teacher checkpoint")
        state=torch.load(a.teacher,weights_only=True,map_location="cpu")
        teacher=Residual(state["width"])
        teacher.load_state_dict(state["net"])
        teacher.cuda().eval().requires_grad_(False)
        del state
    if a.widen:
        if teacher is None:
            raise ValueError("widen requires a teacher checkpoint")
        widen(net,teacher)
        net.eval()
        sample=torch.randint(0,PAD,(8,24),device="cuda")
        with torch.no_grad(), torch.backends.cudnn.flags(enabled=True, allow_tf32=False):
            torch.testing.assert_close(net(sample),teacher(sample),rtol=1e-3,atol=1e-3)
    if not 0<=a.swaps<=1 or not 0<=a.mix<=1:
        raise ValueError("invalid training proportions")
    if a.mix==0:
        teacher=None
    negatives=hard_edits.confusables([k for _,k in trainset]) if a.hard else None
    opt=torch.optim.AdamW(net.parameters(),lr=a.lr,weight_decay=.012,fused=True)
    validation=[b.cuda() for b in dataset(dev,6000,random.Random(SEED+100))]
    start=time.monotonic()
    best=1e9
    path=a.output
    path.mkdir(parents=True,exist_ok=True)
    a.scratch.mkdir(parents=True,exist_ok=True)
    def report(**info):
        s=json.dumps(info,ensure_ascii=True)
        print(s,flush=True)
        with (a.scratch/'events.jsonl').open('a',encoding='ascii') as f: print(s,file=f)
    report(host=os.environ.get('COMPUTERNAME','local'),device=torch.cuda.get_device_name(),torch=str(torch.__version__),
        affinity=owner.cpu_affinity(),train=len(trainset),dev=len(dev),test=len(test),dataset=sha,
        arguments={k:str(v) for k,v in vars(a).items() if k not in ('words','output','scratch','teacher')},
        hard_negatives=len(negatives or []),params=sum(p.numel() for p in net.parameters()))
    total=a.epochs*a.steps
    step=0
    if a.resume:
        state=torch.load(a.scratch/'last.pt',weights_only=True,map_location='cuda')
        net.load_state_dict(state['net'])
        opt.load_state_dict(state['opt'])
        step=state['step']
        best=state['best']
    with concurrent.futures.ProcessPoolExecutor(a.workers,initializer=prepare,initargs=(a.words,negatives,a.swaps)) as pool:
        for batch in stream(pool,total-step,a.batch,a.seed+100000+step,3*a.workers):
            net.train()
            progress=step/total
            lr=a.lr*min(1.,.10+step/max(1,total*.04))*(.06+.94*.5*(1+math.cos(math.pi*progress)))
            for group in opt.param_groups: group['lr']=lr
            x,e,g=torch.from_numpy(batch).to('cuda',non_blocking=True).long()
            opt.zero_grad(set_to_none=True)
            with torch.autocast('cuda',dtype=torch.bfloat16):
                output=net(x)
            objective=loss(output.float(),x,e,g)
            if teacher is not None:
                with torch.no_grad(),torch.autocast('cuda',dtype=torch.bfloat16):
                    y=teacher(x)
                mix=a.mix*(1-.55*max(0.,(progress-.75)/.25))
                objective=(1-mix)*objective+mix*hard_edits.soft_loss(output.float(),y.float(),e,g)
            objective.backward()
            torch.nn.utils.clip_grad_norm_(net.parameters(),1.)
            opt.step()
            step+=1
            if step%a.steps: continue
            epoch=step//a.steps
            stats=evaluate(net,validation)
            if not math.isfinite(stats['loss']): raise RuntimeError('nonfinite loss')
            if stats['loss']<best:
                best=stats['loss']
                model=encode(net)
                atomic(a.scratch/'romaji-v2.bin',model)
                stats.update(sha256=hashlib.sha256(model).hexdigest(),bytes=len(model))
                torch.save(dict(net=net.state_dict(),width=a.width,epoch=epoch),a.scratch/'best.next')
                (a.scratch/'best.next').replace(a.scratch/'best.pt')
                if epoch in (1,5) or epoch%10==0: atomic(path/'preview.bin',model)
            report(epoch=epoch,samples=step*a.batch,seconds=round(time.monotonic()-start,2),lr=round(lr,7),
                   peakVRAM=torch.cuda.max_memory_allocated(),**stats)
            if epoch%5==0 or epoch==a.epochs:
                torch.save(dict(net=net.state_dict(),opt=opt.state_dict(),step=step,best=best),a.scratch/'next.pt')
                (a.scratch/'next.pt').replace(a.scratch/'last.pt')
                atomic(path/'progress.jsonl',(a.scratch/'events.jsonl').read_bytes())
    model=(a.scratch/'romaji-v2.bin').read_bytes()
    report(done=True,best=best,sha256=hashlib.sha256(model).hexdigest(),bytes=len(model))
    atomic(path/'romaji-v2.bin',model)
    for name in ('best.pt','last.pt'):
        if (a.scratch/name).is_file(): atomic(path/name,(a.scratch/name).read_bytes())
    atomic(path/'training.jsonl',(a.scratch/'events.jsonl').read_bytes())

if __name__=='__main__':
    p=argparse.ArgumentParser()
    for arg in ('words','output','scratch'): p.add_argument('--'+arg,type=Path,required=True)
    p.add_argument('--width',type=int,choices=(96,128,160,192,224,256,320,384,640,768),default=160)
    p.add_argument('--batch',type=int,default=1024)
    p.add_argument('--steps',type=int,default=256)
    p.add_argument('--epochs',type=int,default=120)
    p.add_argument('--lr',type=float,default=.0025)
    p.add_argument('--workers',type=int,default=6)
    p.add_argument('--seed',type=int,default=721091)
    p.add_argument('--hard',action='store_true')
    p.add_argument('--teacher',type=Path)
    p.add_argument('--teacher-hash')
    p.add_argument('--mix',type=float,default=.28)
    p.add_argument('--widen',action='store_true')
    p.add_argument('--swaps',type=float,default=0.)
    p.add_argument('--resume',action='store_true')
    train(p.parse_args())
