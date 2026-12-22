"""Validate published lexicon rows, cross-source conflicts and model coverage. Local files only."""
from collections import defaultdict, Counter
from hashlib import sha256
from pathlib import Path
import argparse
import json
import struct
import unicodedata
import zipfile

ASSETS = Path("app/src/main/assets")


def audit(package, dest):
    dest.mkdir(parents=True,exist_ok=True)
    records = defaultdict(set)
    meta = json.loads((ASSETS/"lexicon/manifest.json").read_text(encoding="utf8"))
    for path, expected in meta["inputs"].items():
        if sha256((ASSETS/path).read_bytes()).hexdigest() != expected:
            raise ValueError("stale source: "+path)
    with zipfile.ZipFile(package) as apk:
        for name, expected in meta["outputs"].items():
            if sha256(apk.read("assets/lexicon/"+name)).hexdigest()!=expected:
                raise ValueError("stale package: "+name)
        payloads = []
        for name in sorted(apk.namelist()):
            if name.startswith("assets/") and name.endswith((".dict",".slx",".lm",".onnx","-bigram.bin","-trigram.bin")):
                raw = apk.read(name)
                payloads.append((name,len(raw),sha256(raw).hexdigest()))
        lines=apk.read("assets/lexicon/readings.tsv").decode().splitlines()
        blob=apk.read("assets/ranking/word-bigram.bin")
        n,_,off,start=struct.unpack_from("<4I",blob,8)
        offsets=struct.unpack_from(f"<{n+1}I",blob,off)
        bigrams={blob[start+i:start+j].decode() for i,j in zip(offsets,offsets[1:])}
        neural=set(apk.read("assets/ranking/word-lm-vocab.txt").decode().splitlines())
    raw=0
    with (ASSETS/"usr/share/fcitx5/pinyin/t9-full.txt").open(encoding="utf8") as src:
        for line in src:
            if line.startswith("#") or not line.strip(): continue
            parts=line.rstrip().split("=",1)[1].split("|")
            if len(parts)%2: raise ValueError("uneven reading table")
            for word,reading in zip(parts[::2],parts[1::2]):
                records[word].add(reading)
                raw+=1
    unique=sum(map(len,records.values()))
    counts=Counter()
    review=[]
    for line in lines:
        word,py,category,sources,weight=line.split("\t")
        flags=[]
        if word in records and py not in records[word]: flags.append("other-reading")
        if unicodedata.normalize("NFKC",word)!=word: flags.append("compatibility")
        if len(word)!=py.count("'")+1: flags.append("alignment")
        if not int(weight): flags.append("no-weight")
        if word not in bigrams and word not in neural: flags.append("no-whole-token")
        counts.update(flags)
        if flags: review.append([word,py,category,sources,",".join(flags)])
    downloads=json.loads((ASSETS/"dictionaries/downloads/manifest.json").read_text(encoding="utf8"))["resources"]
    for record in downloads:
        for key in ("source","license","sha256","url","filename","entryCount"):
            if not record.get(key): raise ValueError("incomplete manifest "+key)
    summary=dict(overlay=len(lines),raw=raw,unique=unique,flags=counts,packages=payloads,
                 downloadMetadataOnly=[r["id"] for r in downloads])
    (dest/"audit.json").write_text(json.dumps(summary,indent=2),encoding="utf8")
    (dest/"review.tsv").write_text("word\tpinyin\tcategory\tsource\tflags\n"+"".join("\t".join(r)+"\n" for r in review),encoding="utf8")
    print(len(lines),raw,unique,counts)

if __name__=="__main__":
    parser=argparse.ArgumentParser()
    parser.add_argument("apk",type=Path)
    parser.add_argument("dest",type=Path)
    args=parser.parse_args()
    audit(args.apk,args.dest)
