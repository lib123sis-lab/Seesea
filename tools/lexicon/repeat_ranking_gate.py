#!/usr/bin/env python3
# SPDX-License-Identifier: LGPL-2.1-or-later
"""Reject experimental ranking changes with regressions or unstable fresh runs.

Stricter than the existing historical quality gates; never changes their limits.
Reads diagnostic fixture ranks only. No dictionary or model writes.
"""
import argparse
import hashlib
import json
from pathlib import Path


def evaluate(data, baseline, experiment, fixture):
    if baseline==experiment: raise ValueError('Baseline and experiment must differ')
    reports=data['reports']
    if len(reports)<3:
        raise ValueError('At least three fresh-process repeats required')
    identities=[(r['input'],r['target']) for r in fixture['cases']]
    if not identities or len(set(identities))!=len(identities): raise ValueError('Invalid trusted fixture')
    observed={baseline: [], experiment: []}
    regressions=[]
    improved=set()
    repeat_ids=set()
    for report in reports:
        repeat=report['repeat']
        if repeat in repeat_ids: raise ValueError('Duplicate repeat')
        repeat_ids.add(repeat)
        rows={name: report['measurements'][name]['rows'] for name in observed}
        for name, values in rows.items():
            keys=[(r['input'], r['target']) for r in values]
            if not keys or len(set(keys))!=len(keys): raise ValueError('Empty or duplicate cases')
            if keys!=identities: raise ValueError('Mismatched fixture identity/order')
            ranks=[r['rank'] for r in values]
            if any(r is not None and (type(r) is not int or r<1) for r in ranks):
                raise ValueError('Invalid rank')
            observed[name].append(ranks)
        for index, (before, after) in enumerate(zip(rows[baseline],rows[experiment])):
            b, a=before['rank'], after['rank']
            if b is not None and (a is None or a>b):
                regressions.append({'repeat': repeat, 'input': before['input'],
                    'target': before['target'], 'before': b, 'after': a})
            if a is not None and (b is None or a<b): improved.add(index)
    instability={}
    for name, values in observed.items():
        instability[name]=[{'input': key[0], 'target': key[1], 'ranks': list(ranks)}
            for key, ranks in zip(identities,zip(*values)) if len(set(ranks))>1]
    return {'accepted': not regressions and not any(instability.values()),
        'baseline': baseline, 'experiment': experiment, 'repeats': len(reports),
        'casesPerRepeat': len(identities), 'improvedCases': len(improved),
        'regressions': regressions, 'instability': instability,
        'scope': 'reported host ranks only; process isolation and asset identity require runner evidence; not Android validation or production adoption'}


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--input',type=Path,required=True)
    parser.add_argument('--baseline',default='original-base')
    parser.add_argument('--experiment',required=True)
    parser.add_argument('--fixture',type=Path,required=True)
    parser.add_argument('--output',type=Path,required=True)
    args=parser.parse_args()
    if args.output.exists() or args.output.is_symlink():
        parser.error('Refusing to overwrite an input or prior report')
    fixture_bytes=args.fixture.read_bytes()
    result=evaluate(json.loads(args.input.read_text(encoding='utf-8')),args.baseline,args.experiment,json.loads(fixture_bytes))
    result['fixtureSha256']=hashlib.sha256(fixture_bytes).hexdigest()
    result['inputSha256']=hashlib.sha256(args.input.read_bytes()).hexdigest()
    with args.output.open('x',encoding='utf-8') as stream:
        stream.write(json.dumps(result,ensure_ascii=False,indent=2)+'\n')
    print(json.dumps(result,ensure_ascii=False))
    return 0 if result['accepted'] else 1


if __name__=='__main__': raise SystemExit(main())
