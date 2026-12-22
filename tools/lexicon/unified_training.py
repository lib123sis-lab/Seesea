"""Create a deterministic, provenance-aware training view. No edits to source packs."""
import collections
import json
import pathlib
import re
import sys
import unicodedata

ROOT = pathlib.Path(__file__).resolve().parents[2]
ASSETS = ROOT/'app/src/main/assets'
def records():
    for line in (ASSETS/'usr/share/fcitx5/pinyin/t9-full.txt').read_text(encoding='utf8').splitlines():
        if not line or line.startswith('#'): continue
        key,pairs = line.split('=',1)
        items = pairs.split('|')
        assert len(items)%2==0 and key.isdigit()
        for i in range(0,len(items),2):
            yield 't9-full',items[i],items[i+1]
    for p in sorted((ASSETS/'dictionaries').glob('v056-*-source.txt')):
        for line in p.read_text(encoding='utf8').splitlines():
            if not line or line.startswith('#'): continue
            word,reading,_ = line.rsplit(' ',2)
            yield p.name,word,reading
    for name in ['dictionaries/'+n for n in ('daily-vocabulary','music-vocabulary','personal-vocabulary','verified-vocabulary','common-readings','hotwords')]+[
        'lexicon/readings','hotword/merged','voice/asr-hotwords','voice/rules/cn','voice/rules/cn-hq','ranking/common-phrases']:
        for line in (ASSETS/(name+'.tsv')).read_text(encoding='utf-8-sig').splitlines():
            if not line or line.startswith(('#','词语\t')): continue
            cols=line.split('\t')
            if name=='dictionaries/hotwords': cols=cols[1:]
            if name.startswith(('voice/rules/','ranking/')): cols=cols[1::-1]
            yield name,cols[0],cols[1]

def main(out):
    out.mkdir(parents=True,exist_ok=True)
    index=collections.defaultdict(set)
    variants=collections.defaultdict(set)
    by_source=collections.Counter()
    excluded=collections.Counter()
    words=set()
    for name,word,reading in records():
        by_source[name]+=1
        word=unicodedata.normalize('NFC',word.strip())
        original=unicodedata.normalize('NFC',reading.strip().lower().replace('ü','v'))
        reading=re.sub("[ ’']",'',original)
        if not re.fullmatch('[一-鿿]{1,32}',word) or not re.fullmatch('[a-z]+',reading):
            excluded[name]+=1
            continue
        index[word,reading].add(name)
        variants[word,reading].add(original)
        words.add(word)
    with (out/'readings.tsv').open('w',encoding='utf8',newline='\n') as f:
        for (word,spelling),sources in sorted(index.items()):
            print(word,spelling,','.join(sorted(sources)),'|'.join(sorted(variants[word,spelling])),sep='\t',file=f)
    # Same word may have several readings, but only one segmentation entry.
    with (out/'training.txt').open('w',encoding='utf8',newline='\n') as f:
        for word in sorted(words):
            if len(word)>1: print('w='+word,file=f)
    print(json.dumps(dict(sources=by_source,excluded=excluded,words=len(words),pairs=len(index),
        merged=sum(by_source.values())-sum(excluded.values())-len(index)),ensure_ascii=False,sort_keys=True))
if __name__=='__main__':
    main(pathlib.Path(sys.argv[1]))
