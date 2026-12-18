#!/usr/bin/env python3
"""Measure actual libime with independently enableable game dictionaries."""
import argparse
import json
from pathlib import Path
from run_daily_regression import run, digest

def metrics(rows):
    return {'inputs': len(rows), 'first': sum(r['rank'] == 1 for r in rows),
        'top20': sum(r['rank'] is not None for r in rows)}

def main():
    p = argparse.ArgumentParser()
    for name in ('probe', 'assets', 'daily', 'games', 'output'): p.add_argument('--'+name, type=Path, required=True)
    args = p.parse_args()
    root = Path(__file__).resolve().parents[2]
    data = root/'data/lexicon/games'
    fixture = json.loads((data/'regression.json').read_text(encoding='utf-8'))
    extras = [args.games/(name+'.dict') for name in ('roco-world', 'pns')]
    baseline = run(args.probe.resolve(), args.assets.resolve(), args.daily.resolve(), fixture)
    optimized = run(args.probe.resolve(), args.assets.resolve(), args.daily.resolve(), fixture, extras)
    # Also load both optional packs together and measure the preserved daily fixture.
    daily_fixture = json.loads((root/'data/lexicon/v057/daily-regression.json').read_text(encoding='utf-8'))
    daily_before = run(args.probe.resolve(), args.assets.resolve(), args.daily.resolve(), daily_fixture)
    daily_after = run(args.probe.resolve(), args.assets.resolve(), args.daily.resolve(), daily_fixture, extras)
    regressions = [{'input': b['input'], 'target': b['target'], 'before': b['rank'], 'after': a['rank']}
        for b, a in zip(daily_before, daily_after) if b['rank'] is not None and (a['rank'] is None or a['rank'] > b['rank'])]
    summary = {}
    for pack in ('roco-world', 'pns'):
        summary[pack] = {kind: {'before': metrics([r for r in baseline if r['pack']==pack and r['kind']==kind]),
            'after': metrics([r for r in optimized if r['pack']==pack and r['kind']==kind])} for kind in ('full', 'initials', 'boundary')}
    report = {'engine': 'actual separately built Linux libime probe; not Android device', 'personalHistory': 'not loaded',
        'dictionarySha256': {path.name: digest(path) for path in extras}, 'summary': summary,
        'before': baseline, 'after': optimized, 'dailyBefore': metrics(daily_before), 'dailyAfter': metrics(daily_after),
        'dailyRegressions': regressions, 'deviceVerified': False}
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2)+'\n', encoding='utf-8')
    print(json.dumps({k: report[k] for k in ('summary','dailyBefore','dailyAfter','dailyRegressions')}, ensure_ascii=False, indent=2))
    assert not regressions, 'Game packs displaced daily fixture candidates'
    for query, word in [('wudoukumao','武斗酷猫'), ('wdkm','武斗酷猫'), ('zhanshuangpamishi','战双帕弥什'), ('zspms','战双帕弥什')]:
        assert any(r['input']==query and r['target']==word and r['rank'] is not None for r in optimized), (query, word)
    for row in optimized:
        if row['kind'] == 'boundary': assert row['rank'] is not None, row

if __name__ == '__main__': main()
