#!/usr/bin/env python3
"""Compare production template geometry and line routing over the saved public/negative-control ink corpus.

This never runs the neural model and is not a natural-writing accuracy benchmark.
"""
import argparse
import gzip
import json
from pathlib import Path
import subprocess
import tempfile

root = Path(__file__).resolve().parents[2]
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--jdk', type=Path, required=True)
parser.add_argument('--baseline-ref', required=True)
parser.add_argument('--output', type=Path, required=True)
args = parser.parse_args()
source = Path('app/src/main/java/org/fcitx/fcitx5/android/input/handwriting/offline')
corpus = root/'tests/handwriting/data/corpus-v045.json.gz'
with gzip.open(corpus, 'rt', encoding='utf-8') as inp:
    samples = [s for s in json.load(inp)['samples'] if s['strokes'] and all(s['strokes'])]
wire = '\n'.join(';'.join(' '.join(f'{p[0]},{p[1]}' for p in stroke) for stroke in s['strokes']) for s in samples)+'\n'
java, javac = args.jdk/'bin/java.exe', args.jdk/'bin/javac.exe'
pkg = 'org.fcitx.fcitx5.android.input.handwriting.offline.SymbolCorpusProbe'
with tempfile.TemporaryDirectory(prefix='handwriting-geometry-') as tmp:
    tmp=Path(tmp)
    baseline=tmp/'baseline';baseline.mkdir()
    for name in ['SymbolEvidence.java','InkLayout.java']:
        (baseline/name).write_bytes(subprocess.check_output(['git','show',f'{args.baseline_ref}:{source.as_posix()}/{name}'],cwd=root))
    outputs=[]
    for i, srcdir in enumerate([baseline,root/source]):
        classes=tmp/str(i);classes.mkdir()
        subprocess.run([str(javac),'-encoding','UTF-8','-d',str(classes),str(root/source/'InkGeometry.java'),str(srcdir/'SymbolEvidence.java'),str(srcdir/'InkLayout.java'),str(root/'tests/handwriting/SymbolCorpusProbe.java')],check=True)
        result=subprocess.run([str(java),'-Dfile.encoding=UTF-8','-cp',str(classes),pkg],input=wire,text=True,encoding='utf-8',capture_output=True,check=True)
        rows=result.stdout.splitlines()
        if len(rows)!=len(samples): raise RuntimeError(f'Wrong row count: {len(rows)} / {len(samples)}')
        outputs.append([{'lines':int(line.split('|',2)[0]),'multi':line.split('|',2)[1]=='true',
                         'symbols':sorted(set(line.split('|',2)[2].split('\t'))-set(['']))} for line in rows])
rows=[]
for sample, before, after in zip(samples,*outputs):
    if before!=after:
        rows.append({'name':sample['name'],'group':sample['group'],'before':before,'after':after})
summary={'samples':len(samples),'changed_samples':len(rows),'changes_by_group':{g:sum(row['group']==g for row in rows) for g in sorted({row['group'] for row in rows})},'changes':rows,
         'limitation':'Public/synthetic trajectories; geometry and line routing only, not neural OCR, Android rasterization or real user accuracy.'}
args.output.parent.mkdir(parents=True,exist_ok=True)
args.output.write_text(json.dumps(summary,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
print(json.dumps({k:v for k,v in summary.items() if k!='changes'},ensure_ascii=False))
