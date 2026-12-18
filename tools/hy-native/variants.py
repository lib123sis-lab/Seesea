"""Build lab-only variants of the pinned Hy-MT2 1.25-bit model. No changes to shipped assets."""
from pathlib import Path
import hashlib
import shutil
import struct
import sys
import unicodedata

work = Path(sys.argv[1])
model = work / 'A'
with model.open('rb') as source:
    digest = hashlib.sha256()
    for chunk in iter(lambda: source.read(1024 * 1024), b''):
        digest.update(chunk)
if digest.hexdigest() != 'cc497fe8f033b52b3b8b00a7669e9661435432f9d4cd43f7ed24400c01507a93':
    raise ValueError('Unexpected source digest')
f = model.open('rb')
pack = lambda fmt, *v: struct.pack('<'+fmt, *v)
def read(fmt):
    return struct.unpack('<'+fmt, f.read(struct.calcsize('<'+fmt)))[0]

def string():
    return f.read(read('Q')).decode()

def encode(s):
    b = s.encode()
    return pack('Q', len(b)) + b

formats = {0:'B',1:'b',2:'H',3:'h',4:'I',5:'i',6:'f',7:'?',10:'Q',11:'q',12:'d'}
def value(kind):
    if kind == 8:
        return string()
    if kind == 9:
        sub = read('I')
        return sub, [value(sub) for _ in range(read('Q'))]
    return read(formats[kind])

def serialize(kind, obj):
    if kind == 8:
        return encode(obj)
    if kind == 9:
        sub, items = obj
        return pack('IQ', sub, len(items)) + b''.join(serialize(sub, v) for v in items)
    return pack(formats[kind], obj)

prefix = f.read(24)
magic, version, count, keys = struct.unpack('<4sIQQ', prefix)
assert (magic,version,count,model.stat().st_size)==(b'GGUF',3,354,461860800)
meta = {}
for _ in range(keys):
    key, kind = string(), read('I')
    meta[key] = kind, value(kind)
tensors = []
for _ in range(count):
    name = string()
    dims = [read('Q') for _ in range(read('I'))]
    tensors.append((name,dims,read('I'),read('Q')))
start = (f.tell()+31)//32*32
emb = 'token_embd.weight'
assert (emb,[2048,120818],14,8192) in tensors and start == 5090208
vocab, types, merges = ['tokenizer.ggml.'+s for s in ('tokens','token_type','merges')]
tokens = meta[vocab][1][1]
rules = meta[merges][1][1]
# Preserve the complete byte alphabet, special ids, shared scripts and every
# intermediate BPE piece used by another merge. No language-labelled weights.
direct = [*range(33,127),*range(161,173),*range(174,256)]
mapping = {chr(i):i for i in direct}
mapping.update({chr(256+n):v for n,v in enumerate(i for i in range(256) if i not in direct)})
parents = {piece for rule in rules for piece in rule.split(' ')}
external = set('ARABIC THAI DEVANAGARI ARMENIAN TAMIL BENGALI GEORGIAN TIBETAN KANNADA MALAYALAM SINHALA GUJARATI GURMUKHI TELUGU ORIYA MYANMAR'.split())
drop = set()
for idx,(token,kind) in enumerate(zip(tokens,meta[types][1][1])):
    if kind != 1 or token in parents or len(token)<2:
        continue
    try:
        text = bytes(mapping[ch] for ch in token).decode()
    except (KeyError,UnicodeDecodeError):
        continue
    scripts = {unicodedata.name(c,'?').split()[0] for c in text if c.isalpha()}
    if scripts and scripts <= external:
        drop.add(idx)

def build(label, raw, kind, width, excluded):
    kept = [i for i in range(len(tokens)) if i not in excluded]
    ids = {old:new for new,old in enumerate(kept)}
    removed = {tokens[i] for i in excluded}
    data = bytearray(prefix)
    for key,(tag,obj) in meta.items():
        if key in (vocab,types):
            obj = obj[0], [obj[1][i] for i in kept]
        elif key == merges:
            obj = obj[0], [v for v in rules if v.replace(' ','') not in removed]
        elif key.endswith('_token_id'):
            obj = ids[obj]
        data += encode(key) + pack('I',tag) + serialize(tag,obj)
    rows = (work/raw).read_bytes()
    assert len(rows) == width*len(tokens)
    delta = width*len(kept)-1680*len(tokens)
    assert delta%32 == 0
    for name,dims,t,offset in tensors:
        if name == emb:
            dims,t = [2048,len(kept)],kind
        elif offset>8192:
            offset += delta
        data += encode(name)+pack('I',len(dims))+pack('Q'*len(dims),*dims)+pack('IQ',t,offset)
    path = work/(label+'.gguf')
    with path.open('xb') as out:
        out.write(data)
        out.write(bytes(-len(data)%32))
        f.seek(start)
        out.write(f.read(8192))
        for i in kept:
            out.write(rows[i*width:(i+1)*width])
        f.seek(start+202982432)
        shutil.copyfileobj(f,out)
    print(label,len(kept),path.stat().st_size)

if len(drop)%2:
    drop.remove(min(drop))  # preserve 32-byte alignment of the next tensor
build('B','b',12,1152,set())
if (work / 'c').exists():
    build('D','c',11,880,set())
    build('C','c',11,880,drop)

