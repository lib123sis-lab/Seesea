#!/usr/bin/env python3
"""Host ORT + actual Java decoder probe; Pillow rasterization is not Android Canvas.
XML samples and screenshot variants do not measure this user's natural-touch accuracy.
"""
import argparse,json,struct,subprocess,tempfile,time,xml.etree.ElementTree as ET
from pathlib import Path
import numpy as np
import onnxruntime as ort
from PIL import Image,ImageDraw
p=argparse.ArgumentParser();p.add_argument('--assets',type=Path,required=True);p.add_argument('--xml',type=Path,required=True);p.add_argument('--java',required=True);p.add_argument('--classes',required=True);p.add_argument('--output',type=Path,required=True);args=p.parse_args()
o=ort.SessionOptions();o.intra_op_num_threads=1;o.inter_op_num_threads=1;o.log_severity_level=3
for k in ['session.intra_op.allow_spinning','session.inter_op.allow_spinning']:o.add_session_config_entry(k,'0')
t=time.perf_counter();session=ort.InferenceSession(str(args.assets/'handwriting/rec.onnx'),o,providers=['CPUExecutionProvider']);load=(time.perf_counter()-t)*1000
wanted=set('一二三十人口中山水火木土天你好我哲学宗教陈隆海德格尔胡塞尔康德黑格尔佛道儒书写输入法安全隐私南看海可');images=[];names=[]
for item in ET.parse(args.xml).getroot().iter('character'):
 label=item.findtext('utf8')
 if label not in wanted:continue
 strokes=[[(float(p.attrib['x']),float(p.attrib['y'])) for p in st.findall('point')] for st in item.iter('stroke')]
 points=[p for st in strokes for p in st];minx=min(p[0] for p in points);maxx=max(p[0] for p in points);miny=min(p[1] for p in points);maxy=max(p[1] for p in points)
 side=max(maxx-minx,maxy-miny)/.8;ox=(minx+maxx-side)/2;oy=(miny+maxy-side)/2
 im=Image.new('RGB',(192,192),'white');d=ImageDraw.Draw(im)
 for st in strokes:d.line([((x-ox)/side*192,(y-oy)/side*192) for x,y in st],fill='black',width=9,joint='curve')
 images.append(im);names.append(label)
images.append(Image.new('RGB',(192,192),'white'));names.append('blank')
rng=np.random.default_rng(42)
for i in range(10):
 im=Image.new('RGB',(192,192),'white');d=ImageDraw.Draw(im);d.line([tuple(p) for p in rng.integers(20,172,size=(15,2))],fill='black',width=9,joint='curve');images.append(im);names.append('random-'+str(i))
frames=[];timings=[]
for im in images:
 data=np.asarray(im.resize((48,48),Image.Resampling.BILINEAR),dtype=np.float32).transpose(2,0,1)[None]/127.5-1
 t=time.perf_counter();frames.append(session.run(None,{'x':data})[0][0]);timings.append((time.perf_counter()-t)*1000)
with tempfile.NamedTemporaryFile() as f:
 f.write(struct.pack('>i',len(frames)))
 for frame in frames:f.write(struct.pack('>ii',*frame.shape));f.write(frame.astype('>f4').tobytes())
 f.flush();out=subprocess.check_output([args.java,'-cp',args.classes,'DecodeFrames',str(args.assets/'handwriting/characters.txt'),f.name],text=True)
rows=[]
for line in out.splitlines():
 fields=line.split('\t');i=int(fields[0]);candidates=[x.rsplit(':',1)[0] for x in fields[3:]]
 rows.append({'sample':names[i],'candidates':candidates,'blank_probability':float(fields[1]),'single_glyph_probability':float(fields[2]),'inference_ms':timings[i]})
positive=[r for r in rows if len(r['sample'])==1];negative=[r for r in rows if len(r['sample'])!=1]
result={'runtime':ort.__version__,'load_ms':load,'sample_count':len(positive),'top1':sum(bool(r['candidates']) and r['candidates'][0]==r['sample'] for r in positive),'candidate_hit':sum(r['sample'] in r['candidates'] for r in positive),'rejected_positive':sum(not r['candidates'] for r in positive),'negative_rejected':sum(not r['candidates'] for r in negative),'negative_count':len(negative),'rows':rows,'limits':'Host ORT/Pillow and Java production decoder; XML is external trace data. No Android Canvas or personal natural handwriting validation. Timing is host-only.'}
args.output.parent.mkdir(parents=True,exist_ok=True);args.output.write_text(json.dumps(result,ensure_ascii=False,indent=2)+'\n');print(json.dumps({k:v for k,v in result.items() if k!='rows'},ensure_ascii=False))
