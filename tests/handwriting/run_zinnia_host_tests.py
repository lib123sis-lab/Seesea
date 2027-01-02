#!/usr/bin/env python3
"""Pretrained-model replay compatibility and negative controls, not writer accuracy."""
import argparse,gzip,json,os,pathlib,random,subprocess,tempfile
ROOT=pathlib.Path(__file__).resolve().parents[2]
p=argparse.ArgumentParser();p.add_argument('--java-home',default=os.environ.get('JAVA_HOME',''));p.add_argument('--output',type=pathlib.Path);a=p.parse_args()
java=str(pathlib.Path(a.java_home)/'bin/java') if a.java_home else 'java';javac=str(pathlib.Path(a.java_home)/'bin/javac') if a.java_home else 'javac'
src=ROOT/'app/src/main/java/org/fcitx/fcitx5/android/input/handwriting/offline';tests=ROOT/'tests/handwriting';model=ROOT/'app/src/main/assets/handwriting/handwriting-zh_CN.model';pkg='org.fcitx.fcitx5.android.input.handwriting.offline.'
with tempfile.TemporaryDirectory() as c:
 names=['ZinniaModel','InkGeometry','InkEvidence','InkLayout','SymbolEvidence','RecognitionAlphabet','HandwritingDecision','SingleGlyphDecoder','SequenceDecoder','StrokeCandidates']
 subprocess.run([javac,'-d',c]+[str(src/(n+'.java')) for n in names]+[str(tests/(n+'.java')) for n in ['ZinniaModelTest','ZinniaProbe']],check=True)
 subprocess.run([java,'-cp',c,pkg+'ZinniaModelTest',str(model)],check=True)
 samples=[];missing=[]
 for f in ['corpus-v045','multistroke-review-regressions-v055','small-symbol-regressions-v055']:
  target=tests/'data'/(f+'.json.gz')
  if not target.is_file(): missing.append(f);continue
  samples+=json.load(gzip.open(target))['samples']
 if not samples: raise RuntimeError('No original handwriting corpus available; do not substitute fabricated samples')
 if missing: print('LIMITED COVERAGE: absent historical regression corpora:',', '.join(missing))
 rnd=random.Random(991027)
 for i in range(500):samples.append(dict(name='independent-noise-'+str(i),group='independent-multistroke-noise',strokes=[[[rnd.uniform(0,180),rnd.uniform(0,180)] for _ in range(rnd.randint(2,7))] for _ in range(rnd.randint(2,8))]))
 samples=[s for s in samples if s['strokes'] and all(s['strokes'])]
 wire='\n'.join(';'.join(' '.join(f'{p[0]},{p[1]}' for p in st) for st in s['strokes']) for s in samples)+'\n'
 res=subprocess.run([java,'-Xmx256m','-cp',c,pkg+'ZinniaProbe',str(model)],input=wire,text=True,capture_output=True,check=True);rows=[]
 for sample,line in zip(samples,res.stdout.splitlines()):
  row=dict(name=sample['name'],group=sample['group'],strokes=len(sample['strokes']),matches=[])
  if line:
   g,line=line.split('|');sus,path,multi=g.split(',');row.update(suspect=sus=='true',path=float(path),multi=multi=='true');row['matches']=[dict(text=m.rsplit(',',1)[0],score=float(m.rsplit(',',1)[1])) for m in line.split()]
  rows.append(row)
 summary={}
 for group in sorted(set(r['group'] for r in rows)):
  ss=[r for r in rows if r['group']==group];han=group in ['development','heldout','han-multistroke-comparison','han-connected-split','synthetic-connected'];summary[group]=dict(samples=len(ss),reference_label_top1=sum(bool(r['matches']) and r['matches'][0]['text']==r['name'] for r in ss) if han else None)
 bad=[r for r in rows if r['group']=='independent-multistroke-noise' and not r.get('suspect',True) and not r.get('multi',True) and r['path']<=r['strokes']*1.2 and len(r['matches'])>=2 and r['matches'][0]['score']>=.9 and r['matches'][0]['score']-r['matches'][1]['score']>=1]
 out=dict(summary=summary,rows=rows,independent_noise_seed=991027,missing_reference_corpora=missing,independent_noise_margin_gate_counterexamples=bad,limitation='Tegaki references overlap model training. Compatibility only. SVM cannot rescue rejected OCR; independent natural writer accuracy and Android latency are not established.')
 print(json.dumps(summary,ensure_ascii=False));print('Unsafe margin gate independent negative counterexamples:',len(bad))
 if a.output:a.output.parent.mkdir(parents=True,exist_ok=True);a.output.write_text(json.dumps(out,ensure_ascii=False,indent=2)+'\n')
