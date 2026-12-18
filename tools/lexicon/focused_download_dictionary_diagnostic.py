#!/usr/bin/env python3
# SPDX-License-Identifier: LGPL-2.1-or-later
"""Focused real-libime evidence; run beside existing 197-case audit, not instead of it."""
import argparse
import hashlib
import json
import math
from pathlib import Path
import subprocess

CASES = [
    {'input': 'jxs', 'target': '继续说'},
    {'input': 'mc', 'target': '没错'},
    {'input': 'ysjzs', 'target': '有时间再说'},
    {'input': 'youshijianzaishuo', 'target': '有时间再说'},
    {'input': 'kbky', 'target': '可不可以'},
]

def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

def run(probe, assets, daily, extras):
    command = [str(probe), str(assets), str(daily), *map(str, extras)]
    output = subprocess.check_output(command, input='\n'.join(c['input'] for c in CASES)+'\n',
                                     text=True, encoding='utf8', timeout=300)
    return parse_output(output, CASES)


def parse_output(output, cases):
    groups = []
    for line in output.splitlines():
        if line.startswith('#\t'):
            assert int(line.split('\t')[1]) == len(groups)
            groups.append([])
        else:
            assert groups, 'Candidate before group marker'
            rank, word, score = line.split('\t', 2)
            groups[-1].append({'rank': int(rank), 'word': word, 'score': float(score)})
    assert len(groups) == len(cases)
    result = []
    for case, candidates in zip(cases, groups):
        assert [x['rank'] for x in candidates] == list(range(1, len(candidates)+1))
        assert len(candidates) <= 20
        assert all(math.isfinite(x['score']) for x in candidates), 'Non-finite native score'
        target = next((x for x in candidates if x['word'] == case['target']), None)
        result.append({**case, 'rank': target['rank'] if target else None,
                       'score': target['score'] if target else None, 'candidates': candidates})
    return result

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for key in ('probe', 'assets', 'directory', 'catalogue', 'output'):
        parser.add_argument('--'+key, type=Path, required=True)
    args = parser.parse_args()
    probe, assets = args.probe.resolve(), args.assets.resolve()
    daily = assets/'usr/share/fcitx5/pinyin/dictionaries/daily-cn.dict'
    catalogue = json.loads(args.catalogue.read_text(encoding='utf8'))['resources']
    files = []
    for pack in catalogue:
        assert Path(pack['filename']).name == pack['filename'], 'Unsafe catalogue filename'
        path = (args.directory/pack['filename']).resolve()
        assert path.stat().st_size == pack['bytes'] and digest(path) == pack['sha256'], pack['id']
        files.append(path)
    modes = [('baseline', [])] + [(p['id'], [f]) for p, f in zip(catalogue, files)] + [('catalogue-all', files)]
    results = {name: run(probe, assets, daily, extra) for name, extra in modes}
    for name, rows in results.items():
        for baseline, row in zip(results['baseline'], rows):
            old = {c['word']: c for c in baseline['candidates']}
            # These are observed top20 differences, not proof of dictionary-node provenance.
            row['newTop20Words'] = [c for c in row['candidates'] if c['word'] not in old]
            row['sharedScoreChanges'] = [
                {'word': c['word'], 'before': old[c['word']]['score'], 'after': c['score']}
                for c in row['candidates'] if c['word'] in old and c['score'] != old[c['word']]['score']]
    report = {
        'sourceCommit': subprocess.check_output(['git', 'rev-parse', 'HEAD'], text=True).strip(),
        'engine': 'actual fixed diagnostic libime 1.1.5; existing probe unchanged',
        'personalHistory': 'not loaded', 'deviceVerified': False,
        'probeSha256': digest(probe), 'catalogueSha256': digest(args.catalogue),
        'assetSha256': {str(p.relative_to(assets)): digest(p) for p in [
            daily, assets/'usr/share/libime/zh_CN.lm', assets/'usr/share/libime/sc.dict',
            assets/'usr/share/fcitx5/pinyin/dictionaries/modern-cn.dict',
            assets/'usr/share/fcitx5/pinyin/dictionaries/personal-cn.dict']},
        'resources': [{'id': p['id'], 'sha256': digest(f)} for p, f in zip(catalogue, files)],
        'modes': results,
        'limitation': 'Top20 only; null means not observed. New word is not proven downloaded-node attribution. Existing 197-case quality gate remains required.'}
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2, allow_nan=False)+'\n', encoding='utf8')
    # Keep exact candidates retrievable from job logs even if Actions artifact storage is full.
    for mode, rows in results.items():
        for row in rows:
            print('PENGUIN_FOCUSED_CANDIDATES ' + json.dumps({'mode': mode, **row}, ensure_ascii=False, allow_nan=False))
    print('Focused synthetic fixtures:', len(CASES), 'engine modes:', len(modes))

if __name__ == '__main__':
    main()
