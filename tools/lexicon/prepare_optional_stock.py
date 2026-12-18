#!/usr/bin/env python3
"""Split existing public stock vocabulary into independently usable optional packs.

Does not read personal dictionaries or learned input. Cross-pack overlap is kept
so disabling another pack cannot remove words from this pack; native candidates
must still be checked for duplicate display and ranking separately.
"""
import argparse
import csv
import hashlib
import json
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT/'app/src/main/assets'
PACKS = {'music-cn':('音乐词库','music-vocabulary.tsv',5466),
         'professional-cn':('个人专业词库（公共主题词表）','personal-vocabulary.tsv',1004),
         'hotwords-cn':('热词','hotwords.tsv',454)}

def prepare(output):
    output.mkdir(parents=True,exist_ok=True)
    report=[]
    for identifier,(title,filename,expected) in PACKS.items():
        source=ASSETS/'dictionaries'/filename
        if identifier=='hotwords-cn':
            records=[{'词语':parts[1],'拼音':parts[2]} for line in source.read_text(encoding='utf-8').splitlines()
                     if line.strip() and not line.startswith('#') for parts in [line.split('\t')]]
        else:
            records=list(csv.DictReader(source.read_text(encoding='utf-8').splitlines(),delimiter='\t'))
        entries=set()
        for row in records:
            word=row['词语'].strip();pinyin="'".join(row['拼音'].strip().split())
            assert word and not any(char.isspace() for char in word)
            assert re.fullmatch("[a-z]+(?:'[a-z]+)*",pinyin),word
            entries.add((word,pinyin))
        assert len(entries)==expected,(identifier,len(entries),expected)
        text=''.join(f'{word} {pinyin} 0\n' for word,pinyin in sorted(entries))
        (output/(identifier+'.txt')).write_text(text,encoding='utf-8',newline='\n')
        report.append({'id':identifier,'name':title,'source':filename,'entries':len(entries),
                       'sourceSha256':hashlib.sha256(source.read_bytes()).hexdigest(),
                       'nativeScore':0,'defaultEnabled':False,
                       'scope':'preserved existing vocabulary plus a 1920-2026 curated era list; not a complete century of hotwords'})
    (output/'report.json').write_text(json.dumps(report,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
    return report

if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output',type=Path,required=True)
    args=parser.parse_args()
    print(json.dumps(prepare(args.output),ensure_ascii=False,indent=2))
