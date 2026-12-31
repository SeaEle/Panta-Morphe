# SPDX-License-Identifier: GPL-3.0-or-later
"""Pack only candidate-order weights, never editor or evaluation inputs."""
from pathlib import Path
from build_readings import write
import sys,json,struct,hashlib,math

for file in sys.argv[1:]:
    p=Path(file)
    data=json.loads(p.read_text('utf8'))
    w=data['width'];width=[26,w,w//2,1]
    payload=bytearray(struct.pack('>II',0x464c5231,w))
    for j,layer in enumerate(data['layers']):
        assert len(layer['bias'])==len(layer['weight'])==width[j+1]
        for row,bias in zip(layer['weight'],layer['bias']):
            assert len(row)==width[j] and all(math.isfinite(x) for x in row+[bias])
            payload.extend(struct.pack('>%df'%(len(row)+1),bias,*row))
    write('FlickRank'+str(w),payload,'12-key ranking model. Training checkpoint SHA-256 '+hashlib.sha256(p.read_bytes()).hexdigest())
