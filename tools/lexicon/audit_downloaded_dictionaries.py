#!/usr/bin/env python3
"""Download pinned upstream bytes, decode with real libime, and measure native ranks.
No synthetic model, personal history, or Android/device performance claims.
"""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import time
import urllib.request

PREFIX = 'https://github.com/felixonmars/fcitx5-pinyin-zhwiki/releases/download/0.3.0/'

def download(pack, directory):
    assert re.fullmatch(r'[a-z0-9-]+', pack['id'])
    assert pack['url'] == PREFIX + pack['filename']
    assert re.fullmatch(r'[a-z0-9.-]+', pack['filename'])
    assert 0 < pack['bytes'] <= 64 * 1024 * 1024
    assert re.fullmatch(r'[a-f0-9]{64}', pack['sha256'])
    path = directory / pack['filename']
    if path.exists() and path.stat().st_size == pack['bytes'] and hashlib.sha256(path.read_bytes()).hexdigest() == pack['sha256']:
        return path
    digest = hashlib.sha256(); size = 0
    request = urllib.request.Request(pack['url'], headers={'User-Agent': 'LittlePenguinDictionaryAudit'})
    with urllib.request.urlopen(request, timeout=60) as response, path.open('wb') as output:
        assert response.url.startswith('https://'), 'Insecure redirect'
        while chunk := response.read(65536):
            size += len(chunk)
            assert size <= pack['bytes'], 'Oversized upstream asset'
            digest.update(chunk); output.write(chunk)
    assert size == pack['bytes'] and digest.hexdigest() == pack['sha256'], 'Upstream size/hash mismatch'
    return path

def batch(probe, assets, daily, cases, extras=()):
    assert all('\n' not in c['input'] and '\t' not in c['input'] for c in cases)
    command = [str(probe.resolve()), str(assets.resolve()), str(daily.resolve()), *map(str, extras)]
    started = time.perf_counter()
    output = subprocess.check_output(command, input='\n'.join(c['input'] for c in cases)+'\n', text=True, timeout=300)
    groups = []; current = None
    for line in output.splitlines():
        if line.startswith('#\t'):
            assert int(line.split('\t')[1]) == len(groups)
            current = []; groups.append(current)
        else:
            assert current is not None
            rank, word, score = line.split('\t', 2)
            current.append((int(rank), word, float(score)))
    assert len(groups) == len(cases), 'Missing native fixture results'
    rows = []
    for case, candidates in zip(cases, groups):
        found = next((r for r in candidates if r[1] == case['target']), None)
        rows.append({**case, 'rank': found[0] if found else None})
    return rows, (time.perf_counter()-started)*1000

def main():
    parser = argparse.ArgumentParser()
    for name in ('sources', 'probe', 'assets', 'directory', 'output'):
        parser.add_argument('--'+name, type=Path, required=True)
    parser.add_argument('--catalogue', type=Path)
    args = parser.parse_args(); args.directory.mkdir(parents=True, exist_ok=True)
    packs = json.loads(args.sources.read_text(encoding='utf8'))['resources']
    root = Path(__file__).resolve().parents[2]
    fixture = json.loads((root/'data/lexicon/v057/daily-regression.json').read_text(encoding='utf8'))['cases']
    daily = args.assets/'usr/share/fcitx5/pinyin/dictionaries/daily-cn.dict'
    baseline, baseline_ms = batch(args.probe, args.assets, daily, fixture)
    reports = []; files = []
    for pack in packs:
        path = download(pack, args.directory); files.append(path.resolve())
        decoded = args.directory/(pack['id']+'.txt')
        subprocess.run(['libime_pinyindict', '-d', str(path), str(decoded)], check=True)
        entries = 0; unique = set(); samples = []
        with decoded.open(encoding='utf8') as stream:
            for line in stream:
                parts = line.strip().rsplit(' ', 2)
                if len(parts) != 3: raise ValueError('Unexpected libime dictionary text row')
                word, pinyin, score = parts
                float(score); entries += 1; unique.add(word)
                if len(samples) < 30 and 2 <= len(word) <= 8 and re.fullmatch(r"[a-z]+(?:'[a-z]+)*", pinyin):
                    samples.append({'input': pinyin, 'target': word})
        assert entries > 0 and samples, 'Empty or incompatible dictionary'
        before, _ = batch(args.probe, args.assets, daily, samples)
        after, elapsed_ms = batch(args.probe, args.assets, daily, samples, [path.resolve()])
        visible = sum(c['rank'] is not None for c in after)
        assert visible > 0, 'Loaded dictionary did not produce tested candidates'
        reports.append({**pack, 'nativeVerified': True, 'entryCount': entries, 'uniqueWords': len(unique),
                        'sampleBefore': before, 'sampleAfter': after, 'sampleTop20': visible,
                        'hostLoadAndBatchMs': elapsed_ms})
        decoded.unlink()
        print(pack['id'], entries, 'entries;', visible, 'of', len(samples), 'native sample candidates', flush=True)
    all_rows, all_ms = batch(args.probe, args.assets, daily, fixture, files)
    changes = [{'input': b['input'], 'target': b['target'], 'before': b['rank'], 'after': a['rank']}
               for b, a in zip(baseline, all_rows) if b['rank'] != a['rank']]
    regressions = [c for c in changes if c['before'] is not None and (c['after'] is None or c['after'] > c['before'])]
    report = {'engine': 'Actual fixed diagnostic libime 1.1.5; no Android native replacement',
              'sourceCommit': subprocess.check_output(['git', 'rev-parse', 'HEAD'], text=True).strip(),
              'personalHistory': 'not loaded', 'resources': reports, 'dailyBefore': baseline,
              'dailyAfter': all_rows, 'dailyChanges': changes, 'dailyRegressions': regressions,
              'hostColdAndBatchBeforeMs': baseline_ms, 'hostColdAndBatchAfterMs': all_ms,
              'deviceVerified': False, 'limitation': 'Host loading plus entire batch, not Android key latency or real-user accuracy'}
    if args.catalogue:
        catalogue = json.loads(args.catalogue.read_text(encoding='utf8'))['resources']
        indexed = {p['id']: (p, f) for p, f in zip(reports, files)}
        chosen = []
        for entry in catalogue:
            actual, binary = indexed[entry['id']]
            for key in ('sha256', 'bytes', 'entryCount', 'uniqueWords'):
                assert entry[key] == actual[key], 'Catalogue does not match decoded upstream bytes: '+key
            chosen.append(binary)
        rows, elapsed = batch(args.probe, args.assets, daily, fixture, chosen)
        deltas = [{'input': b['input'], 'target': b['target'], 'before': b['rank'], 'after': a['rank']}
                  for b, a in zip(baseline, rows) if b['rank'] != a['rank']]
        report['catalogueIds'] = [p['id'] for p in catalogue]
        report['catalogueDailyAfter'] = rows
        report['catalogueChanges'] = deltas
        report['catalogueRegressions'] = [c for c in deltas if c['before'] is not None and (c['after'] is None or c['after'] > c['before'])]
        report['catalogueHostColdAndBatchMs'] = elapsed
        print('Actual catalogue regressions:', len(report['catalogueRegressions']))
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2)+'\n', encoding='utf8')
    print('197 daily inputs with all optional resources: regressions', len(regressions))

if __name__ == '__main__': main()
