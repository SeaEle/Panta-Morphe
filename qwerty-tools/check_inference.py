# SPDX-License-Identifier: GPL-3.0-or-later
"""Export synthetic reference activations for checking the Java/ART implementation."""
from pathlib import Path
import sys, numpy as np, torch
from train_edits import ALPHABET, BOS, EOS, EMPTY
from train_gpu import Residual, EMBED
from embed_model import validate

def read(file):
    raw=memoryview(file.read_bytes())
    validate(raw)
    at=8
    def get(n,dtype="<f4"):
        nonlocal at
        a=np.frombuffer(raw[at:],dtype=dtype,count=n)
        at+=a.nbytes
        return a
    def mat(rows,columns):
        return get(rows)[:,None]*get(rows*columns,"i1").reshape(rows,columns)
    model=Residual(int.from_bytes(raw[4:6],"little"))
    for norm in model.norm: norm.running_var.fill_(1.-norm.eps)
    model.embed.weight.data.copy_(torch.from_numpy(mat(39,EMBED)))
    for pos,layer in enumerate([*model.layers,model.readout]):
        n,c,k=layer.weight.shape
        w=mat(n,c*k).reshape(n,k,c).transpose(0,2,1).copy()
        layer.weight.data.copy_(torch.from_numpy(w))
        (layer.bias if layer.bias is not None else model.norm[pos].bias).data.copy_(torch.from_numpy(get(n).copy()))
    assert at==len(raw)
    return model.eval()

def export(root):
    model=read(root/"romaji-v2.bin")
    torch.set_num_threads(1)
    with (root/"reference.tsv").open("w",encoding="utf-8") as f, torch.no_grad():
        for word in "ariga5u 8hayou argtu onegisms konnirija yprpsjolu aiti kannji niku ry0ugaku te9suto abcdefghijklmnopqrstuvwxyz012345".split():
            x=torch.tensor([[BOS]+[ALPHABET.index(c) for c in word]+[EOS]])
            y=model(x)[0].numpy()
            for i,c in enumerate(word):
                if c.isalpha(): y[i+1,ALPHABET.index(c)]-=np.log(.55)
            y[1:,27+EMPTY]-=np.log(.4)
            print(word+"\t"+" ".join(map(str,y.ravel())),file=f)
if __name__=="__main__": export(Path(sys.argv[1]))
