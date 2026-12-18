#!/usr/bin/env python3
"""Freeze source metadata, build assets, compile neutral libime packs and verify.
Call after stopping collectors; never compile a file while it is being rewritten.
"""
import argparse,hashlib,json,os,pathlib,subprocess
from build_v054 import ROOT,ASSETS,build,write
from dictionaries import verify_roundtrip,records

def main():
 ap=argparse.ArgumentParser();ap.add_argument('--converter',type=pathlib.Path,required=True);ap.add_argument('--library-dir',type=pathlib.Path,required=True);args=ap.parse_args()
 data=ROOT/'data/music/v054';combined={}
 for source in [data/'recordings.json',data/'expanded/recordings.json']:
  if source.exists():
   for row in json.loads(source.read_text()):combined[row['id']]=row
 write(data/'recordings.json',json.dumps(list(combined.values()),ensure_ascii=False,separators=(',',':'))+'\n')
 report=build(True)
 env=dict(os.environ);env['LD_LIBRARY_PATH']=str(args.library_dir.resolve())
 outputs={}
 for name in ['personal','daily']:
  source=data/f'{name}-cn-v054.txt';binary=ASSETS/f'usr/share/fcitx5/pinyin/dictionaries/{name}-cn.dict';roundtrip=data/f'{name}-cn-v054.roundtrip.txt'
  subprocess.run([str(args.converter.resolve()),str(source),str(binary)],env=env,check=True)
  subprocess.run([str(args.converter.resolve()),'-d',str(binary),str(roundtrip)],env=env,check=True)
  verify_roundtrip(source.read_text(),roundtrip.read_text())
  outputs[name]={'entries':len(records(roundtrip.read_text())),'sha256':hashlib.sha256(binary.read_bytes()).hexdigest(),'bytes':binary.stat().st_size,'roundtrip':'exact word+pinyin+neutral0 multiset verified'}
 voice=json.loads((ASSETS/'voice/vocabulary-v054.json').read_text());pronunciations=json.loads((ASSETS/'voice/pronunciations-v2.json').read_text())
 chars=set(''.join(x['text'] for x in voice['entries']));missing=sorted(chars-set(pronunciations))
 if missing:
  from pypinyin import pinyin,Style
  for char in missing:
   readings={r[0].replace('ü','v') for r in pinyin(char,style=Style.NORMAL,heteronym=True) if r[0].isascii() and r[0].isalpha()}
   if not readings:raise ValueError('no pronunciation for '+char)
   pronunciations[char]=sorted(readings)
  write(ASSETS/'voice/pronunciations-v2.json',json.dumps(pronunciations,ensure_ascii=False,separators=(',',':')))
 report.update(native_packs=outputs,voice_pronunciation_characters=len(chars),voice_missing_pronunciation_characters=[],voice_added_pronunciation_characters=missing)
 write(data/'manifest.json',json.dumps(report,ensure_ascii=False,indent=2)+'\n')
 print(json.dumps(report,ensure_ascii=False,indent=2))
if __name__=='__main__':main()
