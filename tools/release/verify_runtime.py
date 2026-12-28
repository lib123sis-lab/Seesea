"""Check JNI-only ONNX constructors in final DEX and ARM64 LOAD alignment."""
from pathlib import Path
import json, re, struct, sys, zipfile

NEEDED = {
    ('Lai/onnxruntime/TensorInfo;', '([J[Ljava/lang/String;I)V'),
    ('Lai/onnxruntime/OnnxTensor;', '(JJLai/onnxruntime/TensorInfo;)V'),
}

IME = 'Lorg/fcitx/fcitx5/android/input/'
BAR = IME + 'candidates/horizontal/HorizontalCandidateComponent;'
NEEDED.update({(BAR, 'localCandidateListener'), (BAR, 'emailChipListener'),
               (BAR, 'arithmeticChipListener'), (IME+'preedit/PreeditComponent;', 'localPreeditListener'),
               (IME+'picker/SymbolArithmeticBar;', 'listener')})

def runtime_members(data):
    if not data.startswith(b'dex\n'):
        raise ValueError('Expected DEX')
    def u32(p):
        return struct.unpack_from('<I',data,p)[0]
    def leb(p):
        result = 0
        for shift in range(0,35,7):
            b=data[p]
            p+=1
            result |= (b & 127)<<shift
            if b<128:
                return result,p
        raise ValueError('Bad ULEB128')
    def string(i):
        _,start=leb(u32(u32(60)+4*i))
        return data[start:data.index(0,start)].decode('ascii','replace')
    def typ(i):
        return string(u32(u32(68)+4*i))
    for i in range(u32(96)):
        entry=u32(100)+32*i
        cl=typ(u32(entry))
        if not any(cl==c for c,_ in NEEDED):
            continue
        p=u32(entry+24)
        if not p:
            continue
        sf,p=leb(p)
        inst,p=leb(p)
        direct,p=leb(p)
        _,p=leb(p)
        for count in (sf,inst):
            field=0
            for _ in range(count):
                delta,p=leb(p)
                field+=delta
                _,p=leb(p)
                yield cl,string(u32(u32(84)+8*field+4))
        idx=0
        for _ in range(direct):
            delta,p=leb(p)
            idx+=delta
            _,p=leb(p)
            code,p=leb(p)
            _,proto,name=struct.unpack_from('<HHI',data,u32(92)+8*idx)
            if not code or string(name)!='<init>':
                continue
            pos=u32(76)+12*proto
            args=u32(pos+8)
            params=struct.unpack_from('<%dH'%u32(args),data,args+4) if args else ()
            yield cl,'('+''.join(map(typ,params))+')'+typ(u32(pos+4))

def check(apk):
    found=set()
    lock=Path(__file__).resolve().parents[1]/'native70'/'lock.json'
    expected={'lib/arm64-v8a/'+name for name in json.loads(lock.read_text('utf-8'))['arm64']}
    libraries=set()
    with zipfile.ZipFile(apk) as z:
        for n in z.namelist():
            if re.fullmatch(r'classes\d*\.dex',n):
                dex=z.read(n)
                if b'Lcom/sun/jna/' in dex or b'onnxrt117xx' in dex or b'jnidispatch' in dex:
                    raise ValueError('Retired runtime referenced in '+n)
                found.update(runtime_members(dex))
            if n.startswith('lib/') and n.endswith('.so'):
                if n not in expected or n in libraries:
                    raise ValueError('Unexpected or duplicate library: '+n)
                libraries.add(n)
                b=z.read(n)
                start=struct.unpack_from('<Q',b,32)[0]
                size,num=struct.unpack_from('<HH',b,54)
                loads=[h for j in range(num) if (h:=struct.unpack_from('<II6Q',b,start+j*size))[0]==1]
                if not loads or any(h[-1]<16384 or (h[2]-h[3])%16384 for h in loads):
                    raise ValueError('16 KiB ELF check failed: '+n)
    if expected-libraries or NEEDED-found:
        raise ValueError(f'Missing libraries: {expected-libraries}, missing runtime members: {NEEDED-found}')
    print(f'PASS: {len(libraries)} aligned ARM64 libraries and {len(NEEDED)} JNI constructors and callback fields')

if __name__=='__main__':
    check(Path(sys.argv[1]))
