#!/usr/bin/env python3
# SPDX-License-Identifier: LGPL-2.1-or-later
"""Controlled host search experiments; no production dictionary/engine changes."""
import argparse
import json
import math
from pathlib import Path
import subprocess
from focused_download_dictionary_diagnostic import CASES, digest


def parse_output(output, cases):
    groups = []
    for line in output.splitlines():
        parts = line.split('\t')
        assert len(parts) == 3
        if parts[0] == '#':
            assert int(parts[1]) == len(groups)
            total = int(parts[2]); assert total >= 0
            groups.append({'candidateCount': total, 'candidates': []})
        else:
            assert groups
            rank, word, score = int(parts[0]), parts[1], float(parts[2])
            assert math.isfinite(score) and word
            previous = groups[-1]['candidates']
            assert 0 < rank <= groups[-1]['candidateCount']
            assert not previous or rank > previous[-1]['rank']
            previous.append({'rank': rank, 'word': word, 'score': score})
    assert len(groups) == len(cases)
    for group, case in zip(groups, cases):
        candidates = group['candidates']
        top = [c for c in candidates if c['rank'] <= 20]
        assert [c['rank'] for c in top] == list(range(1, min(20, group['candidateCount'])+1))
        assert all(c['rank'] <= 20 or c['word'] == case['target'] for c in candidates)
        found = next((c for c in candidates if c['word'] == case['target']), None)
        group.update(case)
        group['targetRankAnywhere'] = found['rank'] if found else None
        group['targetScore'] = found['score'] if found else None
    return groups


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('probe', 'assets', 'directory', 'catalogue', 'output'):
        parser.add_argument('--'+name, type=Path, required=True)
    args = parser.parse_args()
    probe, assets = args.probe.resolve(), args.assets.resolve()
    catalogue = json.loads(args.catalogue.read_text(encoding='utf8'))['resources']
    files = []
    for pack in catalogue:
        assert Path(pack['filename']).name == pack['filename']
        file = (args.directory / pack['filename']).resolve()
        assert file.stat().st_size == pack['bytes'] and digest(file) == pack['sha256']
        files.append(file)
    assert files
    daily = assets / 'usr/share/fcitx5/pinyin/dictionaries/daily-cn.dict'
    configurations = [
        ('baseline', 'default', [], CASES),
        ('all-default', 'default', files, CASES),
        ('all-frame-unlimited', 'frame-unlimited', files, CASES),
        ('all-beam-unlimited', 'beam-unlimited', files, CASES),
        ('all-full-match-downloads', 'full-match-downloads', files, CASES),
        ('all-reversed-order', 'default', list(reversed(files)), CASES[:2]),
        ('all-doubled-downloads', 'default', files+files, CASES[:2]),
    ]
    results = {}
    for name, profile, extras, cases in configurations:
        command = [str(probe), str(assets), str(daily), profile, *map(str, extras)]
        output = subprocess.check_output(command,
            input='\n'.join(c['input']+'\t'+c['target'] for c in cases)+'\n',
            text=True, encoding='utf8', timeout=180)
        rows = parse_output(output, cases)
        results[name] = rows
        for row in rows:
            print('PENGUIN_SEARCH_TRACE '+json.dumps({'profile': name, **row}, ensure_ascii=False, allow_nan=False), flush=True)
    report = {
        'sourceCommit': subprocess.check_output(['git', 'rev-parse', 'HEAD'], text=True).strip(),
        'engine': 'fixed host libime 1.1.5, NBest=20; not Android engine',
        'probeSha256': digest(probe), 'catalogueSha256': digest(args.catalogue),
        'assets': {str(p.relative_to(assets)): digest(p) for p in [daily,
            assets/'usr/share/libime/sc.dict', assets/'usr/share/libime/zh_CN.lm',
            assets/'usr/share/fcitx5/pinyin/dictionaries/modern-cn.dict',
            assets/'usr/share/fcitx5/pinyin/dictionaries/personal-cn.dict']},
        'packs': [{'id': p['id'], 'sha256': digest(f)} for p, f in zip(catalogue, files)],
        'configurations': results,
        'limitation': 'Experiments only; frame/beam zero disables one bound, not the fixed backward expansion cap. FullMatch restricts whole-span matching AND suppresses missing-final expansion (pure initials) and partial-long-word matching; it is not an equivalent-feature fix. Printed scores use float max_digits10. No production setting, weights, personal history or 197-case gate changed.'}
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2, allow_nan=False)+'\n', encoding='utf8')


if __name__ == '__main__':
    main()
