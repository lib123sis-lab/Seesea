#!/usr/bin/env python3
# SPDX-License-Identifier: LGPL-2.1-or-later
"""Host experiment only. Never modifies source dictionaries or Android installation."""
import argparse
import hashlib
import json
import math
import shutil
from pathlib import Path
import subprocess
import sys
import time
import urllib.request

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from focused_download_dictionary_diagnostic import CASES, parse_output


def entry(line):
    try:
        word, spelling, value = line.rsplit(maxsplit=2)
        score = float(value)
        if not math.isfinite(score) or not word or not spelling:
            raise ValueError('Invalid dictionary entry')
        return word, spelling, score
    except (ValueError, TypeError) as error:
        raise ValueError('Invalid dictionary entry') from error


def prune(source, output, seen):
    stats = dict(read=0, kept=0, removed=0)
    for line in source:
        if not line.strip(): continue
        record = entry(line)
        stats['read'] += 1
        if record in seen:
            stats['removed'] += 1
        else:
            seen.add(record)
            output.write(line.rstrip('\r\n') + '\n')
            stats['kept'] += 1
    return stats


def digest(path):
    h = hashlib.sha256()
    with path.open('rb') as source:
        for block in iter(lambda: source.read(65536), b''): h.update(block)
    return h.hexdigest()


def rank_changes(before, after):
    if len(before) != len(after): raise ValueError('Mismatched query count')
    changes = []
    for old, new in zip(before, after):
        if (old['input'],old['target']) != (new['input'],new['target']):
            raise ValueError('Mismatched query targets')
        if old['rank'] != new['rank']:
            changes.append(dict(input=new['input'],target=new['target'],before=old['rank'],after=new['rank']))
    return changes


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('assets', 'directory', 'probe', 'catalogue', 'fixture'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--all-subsets', action='store_true')
    parser.add_argument('--merge-only', action='store_true')
    parser.add_argument('--repeats', type=int, choices=range(1, 6), default=1)
    parser.add_argument('--cached-directory', type=Path, help='Reuse downloaded files only after the same size/SHA256 checks')
    parser.add_argument('--engine-label', default='Host libime selected by probe; version not attested by this script')
    parser.add_argument('--source-commit', help='Known Windows worktree commit when Linux cannot resolve its Windows .git file')
    args = parser.parse_args()
    if args.source_commit and (len(args.source_commit) != 40 or any(c not in '0123456789abcdef' for c in args.source_commit)):
        parser.error('--source-commit must be a full lowercase hexadecimal Git commit')
    root = args.directory.resolve()
    root.mkdir(parents=True, exist_ok=False)  # No reuse of an old experiment's results.
    assets = args.assets.resolve()
    definitions = json.loads(args.catalogue.read_text(encoding='utf8'))['resources']
    fixture = json.loads(args.fixture.read_text(encoding='utf8'))['cases']
    assert len(fixture) >= 100
    cases = fixture + [case for case in CASES if (case['input'], case['target']) not in
                       {(c['input'], c['target']) for c in fixture}]
    base_paths = [assets / 'usr/share/libime/sc.dict'] + [
        assets / ('usr/share/fcitx5/pinyin/dictionaries/' + name + '.dict')
        for name in ('modern-cn', 'daily-cn', 'personal-cn')]
    known = set()
    for i, path in enumerate(base_paths):
        text = root / f'base-{i}.txt'
        subprocess.run(['libime_pinyindict', '-d', str(path), str(text)], check=True)
        with text.open(encoding='utf8') as source: known.update(entry(line) for line in source if line.strip())
    raw_files, base_only_files, union_files, stats = [], [], [], []
    union_seen = known.copy()
    for definition in definitions:
        name = definition['filename']
        assert Path(name).name == name and name.endswith('.dict')
        assert definition['url'] == 'https://github.com/felixonmars/fcitx5-pinyin-zhwiki/releases/download/0.3.0/' + name
        raw = root / name
        if args.cached_directory:
            shutil.copyfile(args.cached_directory / name, raw)
        else:
            urllib.request.urlretrieve(definition['url'], raw)
        assert raw.stat().st_size == definition['bytes'] and digest(raw) == definition['sha256']
        text = root / (name + '.txt')
        subprocess.run(['libime_pinyindict', '-d', str(raw), str(text)], check=True)
        profile_stats = {'id': definition['id'], 'originalSha256': digest(raw)}
        for profile, seen, files in [('base-only', known.copy(), base_only_files),
                                      ('base-and-prior-packs', union_seen, union_files)]:
            target_text = root / (name + '.' + profile + '.txt')
            target = root / (name + '.' + profile + '.dict')
            with text.open(encoding='utf8') as source, target_text.open('w', encoding='utf8', newline='\n') as output:
                counts = prune(source, output, seen)
            assert counts['read'] == definition['entryCount']
            subprocess.run(['libime_pinyindict', str(target_text), str(target)], check=True)
            roundtrip = root / (name + '.' + profile + '.roundtrip')
            subprocess.run(['libime_pinyindict', '-d', str(target), str(roundtrip)], check=True)
            with target_text.open(encoding='utf8') as f: expected = {entry(x) for x in f if x.strip()}
            with roundtrip.open(encoding='utf8') as f: actual = {entry(x) for x in f if x.strip()}
            assert expected == actual and len(actual) == counts['kept']
            profile_stats[profile] = {**counts, 'sha256': digest(target)}
            files.append(target)
        stats.append(profile_stats)
        raw_files.append(raw)
        print('PENGUIN_DEDUP_COUNTS ' + json.dumps(profile_stats), flush=True)
    profiles = [('baseline', []), ('original-all', raw_files), ('dedup-base-only', base_only_files),
                ('dedup-base-and-prior-packs', union_files)]
    if args.all_subsets:
        # A standalone pack must never depend on another optional pack being installed.
        # Rebuild each selected subset independently; this still is NOT an Android installer.
        for mask in range(1, (1 << len(raw_files)) - 1):
            selected = [i for i in range(len(raw_files)) if mask & (1 << i)]
            seen = known.copy(); files = []
            for i in selected:
                target_text = root / f'subset-{mask}-{i}.txt'
                target = root / f'subset-{mask}-{i}.dict'
                with (root/(raw_files[i].name+'.txt')).open(encoding='utf8') as source, target_text.open('w',encoding='utf8',newline='\n') as output:
                    counts = prune(source, output, seen)
                subprocess.run(['libime_pinyindict',str(target_text),str(target)],check=True)
                roundtrip = root / f'subset-{mask}-{i}.roundtrip'
                subprocess.run(['libime_pinyindict','-d',str(target),str(roundtrip)],check=True)
                with target_text.open(encoding='utf8') as f: expected = {entry(x) for x in f if x.strip()}
                with roundtrip.open(encoding='utf8') as f: actual = {entry(x) for x in f if x.strip()}
                assert actual == expected and len(actual) == counts['kept']
                files.append(target)
            profiles += [(f'original-subset-{mask}',[raw_files[i] for i in selected]),(f'dedup-subset-{mask}',files)]
    if args.all_subsets or args.merge_only:
        merged_text = root/'merged-full.txt'
        with merged_text.open('w',encoding='utf8',newline='\n') as output:
            for raw in raw_files:
                with (root/(raw.name+'.base-and-prior-packs.txt')).open(encoding='utf8') as source:
                    for line in source: output.write(line)
        merged = root/'merged-full.dict'
        subprocess.run(['libime_pinyindict',str(merged_text),str(merged)],check=True)
        roundtrip = root/'merged-full.roundtrip'
        subprocess.run(['libime_pinyindict','-d',str(merged),str(roundtrip)],check=True)
        with merged_text.open(encoding='utf8') as f: expected = {entry(x) for x in f if x.strip()}
        with roundtrip.open(encoding='utf8') as f: actual = {entry(x) for x in f if x.strip()}
        assert expected == actual
        profiles += [('dedup-single-merged',[merged])]
        for repeat in range(1, args.repeats):
            profiles += [(f'baseline-repeat-{repeat}', []),
                         (f'original-all-repeat-{repeat}', raw_files),
                         (f'dedup-single-merged-repeat-{repeat}', [merged])]
    results = {}
    for name, files in profiles:
        started = time.perf_counter()
        output = subprocess.check_output([str(args.probe.resolve()), str(assets), str(base_paths[2]), *map(str, files)],
            input='\n'.join(c['input'] for c in cases)+'\n', encoding='utf8', timeout=480)
        rows = parse_output(output, cases)
        suffix = '-repeat-' + name.rsplit('-repeat-',1)[1] if '-repeat-' in name else ''
        baseline_name = 'baseline' + suffix
        baseline = results.get(baseline_name, {}).get('rows', rows)
        original_name = name.replace('dedup-subset-', 'original-subset-') if name.startswith('dedup-subset-') else 'original-all' + suffix
        original = results.get(original_name, {}).get('rows', rows)
        rank_value = lambda rank: rank if rank is not None else 21
        summary = {'profile': name, 'queries': len(rows), 'targetFirst': sum(c['rank']==1 for c in rows),
                   'inTop20': sum(c['rank'] is not None for c in rows),
                   'batchElapsedSeconds': time.perf_counter()-started,
                   'baselineReference': baseline_name,
                   'regressions': [change for change in rank_changes(baseline, rows)
                                   if rank_value(change['after']) > rank_value(change['before'])],
                   'originalReference': original_name,
                   'changesFromOriginal': rank_changes(original, rows),
                   'ranks': [{key: row[key] for key in ('input','target','rank','score')} for row in rows],
                   'focused': [row for row in rows if (row['input'],row['target']) in
                       {(c['input'],c['target']) for c in CASES}]}
        results[name] = {'summary': summary, 'rows': rows}
        print('PENGUIN_DEDUP_RESULT ' + json.dumps(summary, ensure_ascii=False, allow_nan=False), flush=True)
    report = {'engine': args.engine_label, 'probeSha256': digest(args.probe),
              'sourceCommit': args.source_commit or subprocess.check_output(['git','rev-parse','HEAD'],text=True).strip(),
              'baseSha256': {str(p.relative_to(assets)): digest(p) for p in base_paths},
              'fixtureSha256': digest(args.fixture), 'packs': stats, 'results': results,
              'limitations': 'Exact duplicate removal experiment. No new corpus, score changes, personal data or production replacement; memory/energy/device behavior not measured.'}
    (root/'report.json').write_text(json.dumps(report,ensure_ascii=False,indent=2)+'\n',encoding='utf8')


if __name__ == '__main__': main()
