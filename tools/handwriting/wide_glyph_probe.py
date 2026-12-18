#!/usr/bin/env python3
"""Investigate wide SINGLE glyph fallback with real bundled sequence model and Java decoder.
Host raster/external traces only; not complete Android recognition nor user accuracy."""
import argparse,gzip,json,struct,subprocess,tempfile
from pathlib import Path
import numpy as np,onnxruntime as ort
from PIL import Image,ImageDraw
p=argparse.ArgumentParser();p.add_argument('--java',default='java');p.add_argument('--classes',required=True);a=p.parse_args()
root=Path(__file__).resolve().parents[2]
with gzip.open(root/'tests/handwriting/data/corpus-v045.json.gz','rt') as f:corpus=json.load(f)
layout=json.loads((root/'tests/evidence/v049/layout-corpus-host.json').read_text())
wanted={(s['group'],s['reference']) for s in layout['wide_reference_glyphs']}
samples=[s for s in corpus['samples'] if (s['group'],s['name']) in wanted]
options=ort.SessionOptions();options.log_severity_level=3;options.intra_op_num_threads=1;options.inter_op_num_threads=1
model=ort.InferenceSession(str(root/'app/src/main/assets/handwriting/rec.onnx'),options,providers=['CPUExecutionProvider'])
frames=[]
for s in samples:
 pts=np.array([p for st in s['strokes'] for p in st]);lo=pts.min(0);hi=pts.max(0);height=hi[1]-lo[1];width=max(48,int(np.ceil(((hi[0]-lo[0])*38.4/max(3,height)+10)/8))*8)
 for factor in (1,.8125):
  im=Image.new('RGB',(width,48),'white');d=ImageDraw.Draw(im)
  for st in s['strokes']:d.line([tuple((np.array(p)-(lo+hi)/2)*38.4/max(3,height)*factor+np.array([width/2,24])) for p in st],fill='black',width=2,joint='curve')
  data=np.asarray(im,dtype=np.float32).transpose(2,0,1)[None]/127.5-1
  frames.append(model.run(None,{'x':data})[0][0])
with tempfile.NamedTemporaryFile() as f:
 f.write(struct.pack('>i',len(frames)))
 for frame in frames:f.write(struct.pack('>ii',*frame.shape)+frame.astype('>f4').tobytes())
 f.flush();output=subprocess.check_output([a.java,'-cp',a.classes,'SequenceProbe',str(root/'app/src/main/assets/handwriting/characters.txt'),f.name],text=True)
decoded=[]
for line in output.splitlines():
 fields=line.split('\t');decoded.append([{'text':v.rsplit('|',1)[0],'score':float(v.rsplit('|',1)[1])} for v in fields[1:]])
rows=[]
for i,s in enumerate(samples):
 primary,secondary=decoded[i*2:i*2+2]
 rows.append({'reference':s['name'],'primary':primary,'secondary':secondary,'agreed_one_glyph':bool(primary and secondary and primary[0]['text']==secondary[0]['text'] and len(primary[0]['text'])==1 and min(primary[0]['score'],secondary[0]['score'])>=.55)})
result={'samples':len(samples),'agreed_single_output':sum(r['agreed_one_glyph'] for r in rows),'agreed_correct_single_output':sum(r['agreed_one_glyph'] and r['primary'][0]['text']==r['reference'] for r in rows),'rows':rows,'limits':__doc__}
(root/'tests/evidence/v049/wide-glyph-host.json').write_text(json.dumps(result,ensure_ascii=False,indent=2)+'\n')
print({k:v for k,v in result.items() if k!='rows'})
