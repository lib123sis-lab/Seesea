#!/usr/bin/env python3
"""Bundled ORT + production Java policy, with host Pillow rasterization.
The saved corpus supports repeatable comparison; it is not personal/device accuracy.
"""
import argparse,gzip,hashlib,json,struct,subprocess,tempfile,time,xml.etree.ElementTree as ET
from pathlib import Path
import numpy as np
import onnxruntime as ort
from PIL import Image,ImageDraw
p=argparse.ArgumentParser();p.add_argument('--assets',type=Path,required=True);p.add_argument('--xml',type=Path);p.add_argument('--corpus',type=Path,required=True);p.add_argument('--java',required=True);p.add_argument('--classes',required=True);p.add_argument('--output',type=Path,required=True);a=p.parse_args()
wanted=set('一二三十人口回日目中山水火木土天你好我哲学宗教陈隆海德格尔胡塞尔康德黑格尔佛道儒书写输入法安全隐私南看海可入大太犬未末士己已巳干千夫失王玉白百田由甲申乌鸟夕多贝见戊戌戍')
if not a.corpus.exists():
 if not a.xml:p.error('--xml is needed to create the pinned corpus')
 chars=[]
 for item in ET.parse(a.xml).getroot().iter('character'):
  chars.append({'name':item.findtext('utf8'),'zh':True,'strokes':[[[float(p.attrib['x']),float(p.attrib['y'])] for p in st.findall('point')] for st in item.iter('stroke')]})
 development=[dict(x,group='development') for x in chars if x['name'] in wanted];other=[x for x in chars if x['name'] not in wanted]
 # Exclude the 512 glyphs already inspected in the preliminary view comparison.
 inspected=set(np.random.default_rng(812).choice(len(other),512,replace=False).tolist())
 remaining=[x for i,x in enumerate(other) if i not in inspected]
 heldout=[dict(remaining[i],group='heldout') for i in np.random.default_rng(1174).choice(len(remaining),512,replace=False)]
 connected=[dict(x,name=x['name'],group='synthetic-connected',strokes=[[p for st in x['strokes'] for p in st]]) for x in heldout[:64]]
 noise=[]
 for seed,count,group in [(42,10,'noise-development'),(60215,300,'noise-heldout')]:
  rng=np.random.default_rng(seed)
  for i in range(count):
   n=15 if seed==42 else int(rng.integers(8,26))
   noise.append({'name':f'noise-{seed}-{i}','zh':True,'group':group,'strokes':[rng.integers(20,172,size=(n,2)).astype(float).tolist()]})
 english={'A':[[(20,180),(100,20),(180,180)],[(55,110),(145,110)]], 'H':[[(30,20),(30,180)],[(170,20),(170,180)],[(30,100),(170,100)]], 'I':[[(55,20),(145,20)],[(100,20),(100,180)],[(55,180),(145,180)]], 'L':[[(40,20),(40,180),(160,180)]], 'N':[[(30,180),(30,20),(170,180),(170,20)]], 'T':[[(20,20),(180,20)],[(100,20),(100,180)]], 'X':[[(20,20),(180,180)],[(180,20),(20,180)]], 'Z':[[(20,20),(180,20),(20,180),(180,180)]]}
 samples=development+heldout+connected+noise+[{'name':k,'zh':False,'group':'synthetic-english','strokes':v} for k,v in english.items()]+[{'name':'blank','zh':True,'group':'empty-tap','strokes':[]},{'name':'tap','zh':True,'group':'empty-tap','strokes':[[[50,50],[50.3,50.5]]]}]
 corpus={'source':'Tegaki simplified Chinese 0.3 external reference traces (GPL-3.0); synthetic noise/English/connected controls','xml_sha256':hashlib.sha256(a.xml.read_bytes()).hexdigest(),'selection_seeds':[812,1174,42,60215],'samples':samples}
 a.corpus.parent.mkdir(parents=True,exist_ok=True)
 with gzip.open(a.corpus,'wt',encoding='utf8') as f:json.dump(corpus,f,ensure_ascii=False,separators=(',',':'))
with gzip.open(a.corpus,'rt',encoding='utf8') as f:corpus=json.load(f)
samples=corpus['samples'];options=ort.SessionOptions();options.intra_op_num_threads=1;options.inter_op_num_threads=1;options.log_severity_level=3
for key in ['session.intra_op.allow_spinning','session.inter_op.allow_spinning']:options.add_session_config_entry(key,'0')
session=ort.InferenceSession(str(a.assets/'handwriting/rec.onnx'),options,providers=['CPUExecutionProvider'])
def image(strokes,extent):
 im=Image.new('RGB',(192,192),'white');d=ImageDraw.Draw(im)
 pts=np.array([p for st in strokes for p in st])
 if not pts.size:return im
 lo=pts.min(0);hi=pts.max(0);side=max((hi-lo).max()/extent,1e-6);origin=(lo+hi-side)/2
 for st in strokes:d.line([tuple((np.array(p)-origin)/side*192) for p in st],fill='black',width=9,joint='curve')
 return im
view_times=[]
with tempfile.TemporaryDirectory(prefix='handwriting-policy-') as tmp:
 binary=Path(tmp)/'samples.bin'
 with binary.open('wb') as f:
  f.write(struct.pack('>i',len(samples)))
  for i,sample in enumerate(samples):
   text=sample['name'].encode();f.write(struct.pack('>H',len(text))+text+struct.pack('>?i',sample['zh'],len(sample['strokes'])))
   for st in sample['strokes']:f.write(struct.pack('>i',len(st))+np.asarray(st,dtype='>f4').tobytes())
   times=[]
   for extent in [.8,.65]:
    im=image(sample['strokes'],extent);data=np.asarray(im.resize((48,48),Image.Resampling.BILINEAR),dtype=np.float32).transpose(2,0,1)[None]/127.5-1
    t=time.perf_counter();frame=session.run(None,{'x':data})[0][0];times.append((time.perf_counter()-t)*1000)
    f.write(struct.pack('>ii',*frame.shape)+frame.astype('>f4').tobytes())
   view_times.append(times)
   if i%200==0:print('host model samples',i,'/',len(samples),flush=True)
 output=subprocess.check_output([a.java,'-cp',a.classes,'DecisionProbe',str(a.assets/'handwriting/characters.txt'),str(binary)],text=True)
rows=[]
for line in output.splitlines():
 stats,old,new,manual=line.split('|');parts=stats.split('\t');i=int(parts[0]);sample=samples[i]
 rows.append({'name':sample['name'],'group':sample['group'],'baseline':old.split('\t')[1:],'updated':new.split('\t')[1:],'manual':manual.split('\t')[1:],'views':int(parts[1]),'suspect':parts[2]=='true','path_ratio':float(parts[3]),'crossings':int(parts[4]),'stroke_favored':parts[5],'host_inference_ms':sum(view_times[i][:int(parts[1])])})
summary={}
for group in sorted({r['group'] for r in rows}):
 rr=[r for r in rows if r['group']==group];negative=group.startswith('noise') or group=='empty-tap'
 summary[group]={'samples':len(rr),'baseline_top1':None if negative else sum(bool(r['baseline']) and r['baseline'][0]==r['name'] for r in rr),'updated_top1':None if negative else sum(bool(r['updated']) and r['updated'][0]==r['name'] for r in rr),'baseline_candidate_hit':None if negative else sum(r['name'] in r['baseline'] for r in rr),'updated_candidate_hit':None if negative else sum(r['name'] in r['updated'] for r in rr),'manual_candidate_hit':None if negative else sum(r['name'] in r['manual'] for r in rr),'baseline_rejected':sum(not r['baseline'] for r in rr),'updated_rejected':sum(not r['updated'] for r in rr),'second_views':sum(r['views']==2 for r in rr),'host_inference_median_ms':float(np.median([r['host_inference_ms'] for r in rr]))}
result={'summary':summary,'corpus_sha256':hashlib.sha256(a.corpus.read_bytes()).hexdigest(),'runtime':ort.__version__,'rows':rows,'limits':'Bundled ORT, actual Java geometry/CTC/decision; host Pillow instead of Android Canvas. External one-reference-per-glyph traces. Synthetic connections are not natural joined handwriting. No user/device accuracy or latency claim.'}
a.output.parent.mkdir(parents=True,exist_ok=True);a.output.write_text(json.dumps(result,ensure_ascii=False,indent=2)+'\n');print(json.dumps(summary,ensure_ascii=False,indent=2))
