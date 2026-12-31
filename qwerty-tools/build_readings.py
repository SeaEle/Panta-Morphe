# SPDX-License-Identifier: GPL-3.0-or-later
"""Make a minimal word automaton from exactly the public dictionary used by the IME.
The index includes the full lookup dictionary, never personal words. It is not
an input to training, and contains no error examples, labels or learned weights.
"""
from pathlib import Path
import struct, hashlib, sys, base64, textwrap, zlib

def index(words):
    trie={}
    for word in words:
        p=trie
        for c in word: p=p.setdefault(c,{})
        p['']=True
    ids={}
    nodes=[]
    edges=[]
    def build(p):
        mask=(1<<26) if '' in p else 0
        children=[]
        for c in sorted(p):
            if not c: continue
            mask|=1<<(ord(c)-97)
            children.append(build(p[c]))
        key=(mask,*children)
        if key in ids:return ids[key]
        nid=len(nodes)
        ids[key]=nid
        nodes.append((mask,len(edges)))
        edges.extend(children)
        return nid
    root=build(trie)
    data=bytearray(struct.pack('<4sIII',b'PDI1',len(nodes),len(edges),root))
    # Store in columns to improve compression.
    for col in (0,1):
        for row in nodes: data.extend(struct.pack('<I',row[col]))
    for item in edges: data.extend(struct.pack('<I',item))
    print('spellings',len(words),'states',len(nodes),'edges',len(edges),'bytes',len(data))
    return zlib.compress(data,9)

def write(name,binary,description):
    target=Path("extensions/panta-extension/src/main/java/dev/mozkey/bridge")/(name+'.java')
    b=base64.b64encode(binary).decode('ascii')
    body=',\n'.join(' +\n'.join('                "' + x + '"' for x in textwrap.wrap(b[i:i+48000],120))
                     for i in range(0,len(b),48000))
    digest=hashlib.sha256(binary).hexdigest()
    print(name,len(binary),digest)
    target.write_text(f"""// SPDX-License-Identifier: GPL-3.0-or-later
// {description}
// SHA-256 {digest}
package dev.mozkey.bridge;

final class {name} {{
    static final int BYTES={len(binary)};
    static String[] chunks() {{
        return new String[] {{
{body}
        }};
    }}
}}
""", encoding='utf-8')

if __name__=='__main__':
    src=Path(sys.argv[1])
    if hashlib.sha256(src.read_bytes().replace(b'\r\n',b'\n')).hexdigest()!='b031f56dcc4c7ca58dfc5f2e21b7d4c6807a2da77728dc4055570d3616c22f01':
        raise ValueError('expected bundled readings')
    keys=set()
    for line in src.read_text(encoding='utf-8-sig').splitlines():
        keys.update(line.split('\t')[1].split())
    binary=index(keys)
    write('ReadingData',binary,'Generated from meltype_dict.zip by qwerty-tools/build_readings.py. See THIRD_PARTY_NOTICES.md.')
