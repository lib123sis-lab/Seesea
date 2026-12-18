#!/usr/bin/env python3
"""Synthetic uppercase stroke probe, not natural English handwriting evaluation."""
import argparse,json,struct,subprocess,tempfile
from pathlib import Path
import numpy as np
import onnxruntime as ort
from PIL import Image,ImageDraw
p=argparse.ArgumentParser();p.add_argument('--assets',type=Path,required=True);p.add_argument('--java',required=True);p.add_argument('--classes',required=True);p.add_argument('--output',type=Path,required=True);a=p.parse_args()
glyphs={'A':[[(20,180),(100,20),(180,180)],[(55,110),(145,110)]], 'H':[[(30,20),(30,180)],[(170,20),(170,180)],[(30,100),(170,100)]], 'I':[[(55,20),(145,20)],[(100,20),(100,180)],[(55,180),(145,180)]], 'L':[[(40,20),(40,180),(160,180)]], 'N':[[(30,180),(30,20),(170,180),(170,20)]], 'T':[[(20,20),(180,20)],[(100,20),(100,180)]], 'X':[[(20,20),(180,180)],[(180,20),(20,180)]], 'Z':[[(20,20),(180,20),(20,180),(180,180)]]}
o=ort.SessionOptions();o.intra_op_num_threads=1;o.inter_op_num_threads=1;o.log_severity_level=3
s=ort.InferenceSession(str(a.assets/'handwriting/rec.onnx'),o,providers=['CPUExecutionProvider']);frames=[]
for strokes in glyphs.values():
 im=Image.new('RGB',(192,192),'white');d=ImageDraw.Draw(im)
 for st in strokes:d.line(st,fill='black',width=9,joint='curve')
 data=np.asarray(im.resize((48,48),Image.Resampling.BILINEAR),dtype=np.float32).transpose(2,0,1)[None]/127.5-1
 frames.append(s.run(None,{'x':data})[0][0])
with tempfile.NamedTemporaryFile() as f:
 f.write(struct.pack('>i',len(frames)))
 for frame in frames:f.write(struct.pack('>ii',*frame.shape));f.write(frame.astype('>f4').tobytes())
 f.flush();out=subprocess.check_output([a.java,'-cp',a.classes,'DecodeFrames',str(a.assets/'handwriting/characters.txt'),f.name,'en'],text=True)
rows=[]
for name,line in zip(glyphs,out.splitlines()):
 candidates=[x.rsplit(':',1)[0] for x in line.split('\t')[3:]];rows.append({'expected':name,'candidates':candidates})
r={'synthetic_sample_count':len(rows),'top1':sum(bool(r['candidates']) and r['candidates'][0]==r['expected'] for r in rows),'rows':rows,'limits':'Synthetic eight uppercase vector glyphs, host Pillow and ORT. No lowercase/natural-writing accuracy inference.'};a.output.write_text(json.dumps(r,ensure_ascii=False,indent=2)+'\n');print(r)
