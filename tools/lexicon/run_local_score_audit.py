#!/usr/bin/env python3
# SPDX-License-Identifier: LGPL-2.1-or-later
"""Run read-only native score traces and isolated personal-learning fixtures.

Requires the fixed host libime probes; never operates on Android/user files.
"""
import argparse
import hashlib
import json
import math
from pathlib import Path
import subprocess
from focused_download_dictionary_diagnostic import CASES


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def report_path(output,protected_roots):
    resolved=output.resolve()
    if any(resolved.is_relative_to(root.resolve()) for root in protected_roots):
        raise ValueError('Report must be outside asset/download directories')
    if output.exists() or output.is_symlink():
        raise FileExistsError('Refusing to overwrite input, program, source, or prior report')
    return resolved


def inspect_trace(raw,query):
    rows=[line.split('\t') for line in raw.splitlines()]
    widths={'T':5,'C':5,'N':10,'P':5}
    for row in rows:
        if not row or row[0] not in widths or len(row)!=widths[row[0]]:
            raise ValueError('Malformed native score trace')
        numeric={'T':row[2:],'C':[row[1],*row[3:]],'N':[row[1],*row[3:]],'P':row[1:]}[row[0]]
        if not all(math.isfinite(float(v)) for v in numeric): raise ValueError('Non-finite trace')
    candidates=[r for r in rows if r[0]=='C']
    if len({r[1] for r in candidates})!=len(candidates): raise ValueError('Duplicate candidate rank')
    paths=[r for r in rows if r[0]=='P']
    if len({r[1] for r in paths})!=len(paths): raise ValueError('Duplicate rescore rank')
    totals={int(r[1]):float(r[4]) for r in paths}
    differences=[{'rank':int(c[1]),'engineScore':float(c[3]),'sequentialScore':totals[int(c[1])]}
        for c in candidates if int(c[1]) in totals and not math.isclose(totals[int(c[1])],float(c[3]),abs_tol=1e-5)]
    if query=='kbky':
        if not {1,2}.issubset(totals) or not {1,2}.issubset({int(c[1]) for c in candidates}):
            raise ValueError('Missing kbky top-two candidate/rescore evidence')
        if any(d['rank']<=2 for d in differences): raise ValueError('kbky top-two rescore differs')
    return candidates,differences


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    for name in ('probe','learning-probe','reference','assets','directory','output'):
        parser.add_argument('--'+name,type=Path,required=True)
    args=parser.parse_args()
    repo=Path(__file__).resolve().parents[2]
    assets=args.assets.resolve()
    output=report_path(args.output,[assets,args.directory])
    daily=assets/'usr/share/fcitx5/pinyin/dictionaries/daily-cn.dict'
    manifest_path=repo/'app/src/main/assets/dictionaries/downloads/manifest.json'
    packs=json.loads(manifest_path.read_text())['resources']
    extras=[]
    for pack in packs:
        path=args.directory/pack['filename']
        assert path.stat().st_size==pack['bytes'] and digest(path)==pack['sha256']
        extras.append(str(path))
    protected=[p for p in assets.rglob('*') if p.is_file()]+[Path(p) for p in extras]
    hashes={str(p):digest(p) for p in protected}
    traces=[]; learning=[]
    for repeat in range(3):
        for mode,paths in [('base',[]),('downloads',extras)]:
            for case in CASES:
                command=[str(args.probe),str(assets),str(daily),case['input'],case['target'],*paths]
                raw=subprocess.check_output(command,text=True,timeout=90)
                candidates,differences=inspect_trace(raw,case['input'])
                # Cross-check the unchanged score/order against the existing native probe.
                reference=subprocess.check_output([str(args.reference),str(assets),str(daily),'default',*paths],
                    input=case['input']+'\t'+case['target']+'\n',text=True,timeout=90)
                expected=[r.split('\t') for r in reference.splitlines()[1:]]
                parity=(len(candidates)==len(expected)
                    and [(r[1],r[2]) for r in candidates]==[(r[0],r[1]) for r in expected]
                    and all(math.isclose(float(a[3]),float(b[2]),abs_tol=1e-6) for a,b in zip(candidates,expected)))
                # Separate processes can expose the engine's pre-existing tie/
                # search instability. Keep both results rather than call it parity.
                if case['input']=='kbky': assert parity, (repeat,mode,case)
                # A lattice node caches its best state; a different NBest path may
                # not equal an independent sequential LM rescore. Record, don't
                # replace the actual engine score or globally assume equality.
                traces.append({'repeat':repeat,'mode':mode,**case,'raw':raw,
                    'referenceExactParity':parity,'referenceRaw':reference,'sequentialRescoreDifferences':differences})
        result=subprocess.check_output([str(args.learning_probe),str(assets),str(daily),'kbky','可不可以'],text=True,timeout=90)
        values={k:int(v) for k,v in (line.split('\t') for line in result.splitlines())}
        assert values['before']==2 and values['learned']==values['restored']==1 and values['fresh']==2
        learning.append({'repeat':repeat,**values})
        print('score-and-learning-repeat',repeat,'passed',flush=True)
    assert hashes=={str(p):digest(p) for p in protected}, 'Test inputs changed'
    report={'scope':'fixed Linux libime 1.1.5-1, no Android/device claim; no private history loaded',
        'productionRankingChanged':False,'manifestSha256':digest(manifest_path),
        'probeHashes':{str(p):digest(p) for p in (args.probe,args.reference,args.learning_probe)},
        'sourceHashes':{name:digest(repo/'tools/lexicon'/name) for name in ('candidate_score_trace.cpp','personal_learning_probe.cpp','run_local_score_audit.py')},
        'inputHashes':hashes,'referenceComparisons':len(traces),
        'referenceExactMatches':sum(t['referenceExactParity'] for t in traces),'traces':traces,'learning':learning,
        'nodeFields':['N','rank','word','from','to','dictionaryCost','cachedViterbiScore','modelIndex','unknown','recomputedTransition'],
        'note':'Cached node score/state may belong to another best path. P is an independent sequential LM rescore from null state and EOS, not a replacement engine score. Nonmatching paths are recorded. Only kbky top two are required to match for that narrow observation. Dictionary source cannot be inferred from overlap. Learning is an isolated synthetic choice saved/reloaded in memory, not app backup integration.'}
    with output.open('x',encoding='utf-8') as stream:
        stream.write(json.dumps(report,ensure_ascii=False,indent=2)+'\n')


if __name__=='__main__': main()
