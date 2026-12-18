#!/usr/bin/env python3
"""Whole-line bundled ONNX + real Java CTC. Assembled external glyph trajectories,
not natural phrase handwriting or Android Canvas; no device accuracy claim."""
import argparse,gzip,json,math,struct,subprocess,tempfile,time,os
from pathlib import Path
import numpy as np,onnxruntime as ort
from PIL import Image,ImageDraw
root=Path(__file__).resolve().parents[2]
p=argparse.ArgumentParser();p.add_argument('--classes',required=True);p.add_argument('--java',default=os.environ.get('JAVA','java'));args=p.parse_args()
with gzip.open(root/'tests/handwriting/data/corpus-v045.json.gz','rt') as f:corpus=json.load(f)
glyphs={s['name']:s['strokes'] for s in corpus['samples'] if s['group'] in ('development','heldout')}
phrases=['你好','哲学','宗教','陈隆','南看海','可不可以','输入法','安全隐私','海德格尔','胡塞尔','康德','黑格尔','你好我','天地人','中国','我爱你']
phrases=[p for p in phrases if all(c in glyphs for c in p)]
options=ort.SessionOptions();options.log_severity_level=3;options.intra_op_num_threads=1;options.inter_op_num_threads=1
s=ort.InferenceSession(str(root/'app/src/main/assets/handwriting/rec.onnx'),options,providers=['CPUExecutionProvider'])
frames=[];rows=[]
for phrase in phrases:
 for factor in (1,.8125):
  im=Image.new('RGB',(len(phrase)*48+8,48),'white');d=ImageDraw.Draw(im)
  for i,c in enumerate(phrase):
   st=glyphs[c];p=np.array([p for x in st for p in x]);lo=p.min(0);hi=p.max(0);extent=max(hi-lo)
   origin=(lo+hi)/2
   for stroke in st:
    xy=[tuple((np.array(p)-origin)*38.4/extent*factor+np.array([i*48+28,24])) for p in stroke]
    d.line(xy,fill='black',width=2,joint='curve')
  data=np.asarray(im,dtype=np.float32).transpose(2,0,1)[None]/127.5-1
  started=time.perf_counter();out=s.run(None,{'x':data})[0][0];frames.append(out)
  rows.append({'reference':phrase,'factor':factor,'width':im.width,'host_inference_ms':(time.perf_counter()-started)*1000})
with tempfile.NamedTemporaryFile() as f:
 f.write(struct.pack('>i',len(frames)))
 for frame in frames:f.write(struct.pack('>ii',*frame.shape)+frame.astype('>f4').tobytes())
 f.flush()
 result=subprocess.check_output([args.java,'-cp',args.classes,'SequenceProbe',str(root/'app/src/main/assets/handwriting/characters.txt'),f.name],text=True)
for line in result.splitlines():
 fields=line.split('\t');rows[int(fields[0])]['candidates']=[{'text':t.rsplit('|',1)[0],'score':float(t.rsplit('|',1)[1])} for t in fields[1:]]
out={'samples':len(phrases),'exact_primary':sum(r['factor']==1 and bool(r['candidates']) and r['candidates'][0]['text']==r['reference'] for r in rows),'rows':rows,'limits':__doc__}
(root/'tests/evidence/v049/sequence-model-host.json').write_text(json.dumps(out,ensure_ascii=False,indent=2)+'\n')
print(json.dumps(out,ensure_ascii=False,indent=2))
