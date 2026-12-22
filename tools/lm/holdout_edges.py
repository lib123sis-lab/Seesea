"""Compare two WBM1 models on identical segmentation of unseen Wikipedia lines."""
import collections
import json
import pathlib
import re
import struct
import sys

def model(path):
    data = pathlib.Path(path).read_bytes()
    assert data[:4]==b'WBM1'
    count,nedges,offset,strings,_,_,table,edges=struct.unpack_from('<8I',data,8)
    assert edges + nedges*6 == len(data)
    starts = struct.unpack_from(f'<{count+1}I',data,offset)
    words = [data[strings+a:strings+b].decode() for a,b in zip(starts,starts[1:])]
    index = struct.unpack_from(f'<{count+1}I',data,table)
    return {word: {words[i] for i,_ in struct.iter_unpack('<Ih',data[edges+6*a:edges+6*b])}
            for word,a,b in zip(words,index,index[1:])}

def evaluate(corpus,lexicon,paths):
    models=[model(p) for p in paths]
    vocab={row.strip().split('=',1)[1] for row in pathlib.Path(lexicon).read_text(encoding='utf8').splitlines()}
    total=0
    counts=collections.Counter()
    with open(corpus,'rb') as f:
        f.seek(300*1024*1024)
        f.readline()
        for _ in range(6000):
            line=f.readline()
            if not line: break
            for seq in re.findall('[一-鿿]+',json.loads(line)['completion']):
                last=None
                i=0
                while i<len(seq):
                    j=min(i+6,len(seq))
                    while j>i+1 and seq[i:j] not in vocab: j-=1
                    word=seq[i:j]
                    if last:
                        total+=1
                        for n,m in enumerate(models):
                            counts[n]+=word in m.get(last,())
                    last=word
                    i=j
    assert total>0
    print('edges',total,'hits',[counts[i] for i in range(len(paths))])
if __name__=='__main__':
    evaluate(sys.argv[1],sys.argv[2],sys.argv[3:])
