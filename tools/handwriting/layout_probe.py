#!/usr/bin/env python3
"""Actual Java layout over saved external traces. Not device or user handwriting accuracy."""
import argparse,gzip,json,struct,subprocess,tempfile
from pathlib import Path
p=argparse.ArgumentParser();p.add_argument('--java',default='java');p.add_argument('--classes',required=True);a=p.parse_args()
r=Path(__file__).resolve().parents[2]
with gzip.open(r/'tests/handwriting/data/corpus-v045.json.gz','rt') as f:samples=json.load(f)['samples']
with tempfile.NamedTemporaryFile() as f:
 f.write(struct.pack('>i',len(samples)))
 for s in samples:
  name=s['name'].encode();f.write(struct.pack('>H',len(name))+name+struct.pack('>i',len(s['strokes'])))
  for st in s['strokes']:
   f.write(struct.pack('>i',len(st)))
   for x,y in st:f.write(struct.pack('>ff',x,y))
 f.flush();out=subprocess.check_output([a.java,'-cp',a.classes,'LayoutProbe',f.name],text=True)
rows=[]
for line in out.splitlines():
 i,name,multi,count=line.split('\t');s=samples[int(i)];rows.append(dict(reference=name,group=s['group'],multi=multi,lines=int(count)))
real=[x for x in rows if x['group'] in ['development','heldout']]
result=dict(samples=len(samples),single_glyph_samples=len(real),single_glyph_split_rows=[x for x in real if x['lines']>1],wide_reference_glyphs=[x for x in real if x['multi']=='true'],limits=__doc__)
(r/'tests/evidence/v049/layout-corpus-host.json').write_text(json.dumps(result,ensure_ascii=False,indent=2)+'\n')
print({k:(len(v) if isinstance(v,list) else v) for k,v in result.items()})
