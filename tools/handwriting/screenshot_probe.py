#!/usr/bin/env python3
"""One independent cropped user screenshot, nine variations, host rasterization only."""
import argparse,json,struct,subprocess,tempfile
from pathlib import Path
import numpy as np
import onnxruntime as ort
from PIL import Image,ImageFilter
p=argparse.ArgumentParser();p.add_argument('--assets',type=Path,required=True);p.add_argument('--image',type=Path,required=True);p.add_argument('--java',required=True);p.add_argument('--classes',required=True);p.add_argument('--output',type=Path,required=True);a=p.parse_args()
g=Image.open(a.image).convert('L');box=g.point(lambda p:255 if p<100 else 0).getbbox();g=g.crop(box);side=round(max(g.size)/.8);canvas=Image.new('L',(side,side),255);canvas.paste(g,((side-g.width)//2,(side-g.height)//2));canvas=canvas.resize((192,192),Image.Resampling.BILINEAR)
o=ort.SessionOptions();o.intra_op_num_threads=1;o.inter_op_num_threads=1;o.log_severity_level=3;s=ort.InferenceSession(str(a.assets/'handwriting/rec.onnx'),o,providers=['CPUExecutionProvider']);frames=[];cases=[]
for angle in [0,-8,8]:
 for kind in ['normal','thinner','thicker']:
  im=canvas.rotate(angle,resample=Image.Resampling.BICUBIC,fillcolor=255)
  if kind=='thinner':im=im.filter(ImageFilter.MaxFilter(3))
  if kind=='thicker':im=im.filter(ImageFilter.MinFilter(3))
  data=np.asarray(im.convert('RGB').resize((48,48),Image.Resampling.BILINEAR),dtype=np.float32).transpose(2,0,1)[None]/127.5-1
  frames.append(s.run(None,{'x':data})[0][0]);cases.append(f'{angle}:{kind}')
with tempfile.NamedTemporaryFile() as f:
 f.write(struct.pack('>i',len(frames)))
 for frame in frames:f.write(struct.pack('>ii',*frame.shape));f.write(frame.astype('>f4').tobytes())
 f.flush();out=subprocess.check_output([a.java,'-cp',a.classes,'DecodeFrames',str(a.assets/'handwriting/characters.txt'),f.name],text=True)
rows=[{'variation':name,'candidates':[x.rsplit(':',1)[0] for x in line.split('\t')[3:]]} for name,line in zip(cases,out.splitlines())]
r={'independent_user_glyphs':1,'variants':9,'top1_ke':sum(bool(r['candidates']) and r['candidates'][0]=='可' for r in rows),'rows':rows,'limits':'Nine transformations of a single cropped screenshot. Host ORT and Java production decoder, not touch-path preprocessing or personal accuracy estimate.'};a.output.write_text(json.dumps(r,ensure_ascii=False,indent=2)+'\n');print(r)
