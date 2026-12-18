#!/usr/bin/env python3
"""Produce a cross-pack deduplication plan for the T7b lexicon review.

Project policy (see the shipped pack READMEs) is that every package keeps the
entries it needs to be usable on its own, so this tool does **not** touch any
shipped artifact.  It answers the review question instead:

* for each package below the core, how many ``word+pinyin`` pairs are already
  covered by a strictly higher-priority package (candidates for removal);
* how many words merely share a spelling with a higher package but keep a
  different reading (ambiguous -- keep both);
* what the totals look like before and after such a removal.

Priority order: rime > 专业/百科 (thuocl, professional) > 通用 (games, music,
hotwords, dialect, sogou) > wiki (zhwiki, zhwikisource, zhwiktionary).

For every package it writes ``<output>/<id>.kept.txt`` (the rows that would
survive), ``<output>/<id>.duplicates.tsv`` (the candidates, with the covering
package named) and one ``dedupe-plan.json`` + ``dedupe-plan.md``.
"""
from __future__ import annotations

import argparse
import collections
import datetime
import json
from pathlib import Path

from lexicon_common import (TIER_LABELS, default_packages, load_package,
                            normalize_pinyin, normalize_word, stable_hash, write_json)


def scan_hashes(packages, dump_dir, binary=None):
    seen = {}
    for package in packages:
        pairs, words = set(), set()
        for word, pinyin, _score in load_package(package, dump_dir, binary):
            word = normalize_word(word)
            pairs.add(stable_hash(word + '\x1f' + normalize_pinyin(pinyin)))
            words.add(stable_hash(word))
        seen[package['id']] = {'pairs': pairs, 'words': words, 'package': package}
        print(f'scanned {package["id"]}: {len(pairs)} pairs', flush=True)
    return seen


def plan(packages, dump_dir, output, binary=None):
    output = Path(output)
    output.mkdir(parents=True, exist_ok=True)
    seen = scan_hashes(packages, dump_dir, binary)
    by_tier = collections.defaultdict(list)
    for package in packages:
        by_tier[package['tier']].append(package['id'])

    # Higher-tier coverage set per package, built once in priority order.
    coverage = {}
    covered_pairs, covered_words = set(), set()
    for tier in sorted(by_tier):
        for pid in by_tier[tier]:
            coverage[pid] = (set(covered_pairs), set(covered_words))
        for pid in by_tier[tier]:
            covered_pairs |= seen[pid]['pairs']
            covered_words |= seen[pid]['words']

    rows = {}
    for package in packages:
        pid = package['id']
        higher_pairs, higher_words = coverage[pid]
        higher_ids = [other for other in packages
                      if other['tier'] < package['tier']]
        duplicates = collections.Counter()
        same_word_other_reading = 0
        kept = 0
        kept_rows, duplicate_rows = [], []
        for word, pinyin, score in load_package(package, dump_dir, binary):
            word = normalize_word(word)
            pinyin = normalize_pinyin(pinyin)
            pair_hash = stable_hash(word + '\x1f' + pinyin)
            if pair_hash in higher_pairs:
                covering = next(other['id'] for other in higher_ids
                                if pair_hash in seen[other['id']]['pairs'])
                duplicates[covering] += 1
                duplicate_rows.append((word, pinyin, covering))
            else:
                kept += 1
                kept_rows.append((word, pinyin, score))
                if stable_hash(word) in higher_words:
                    same_word_other_reading += 1
        with (output / f'{pid}.kept.txt').open('w', encoding='utf-8', newline='\n') as stream:
            for word, pinyin, score in kept_rows:
                stream.write(f'{word} {pinyin} {score:g}\n')
        with (output / f'{pid}.duplicates.tsv').open('w', encoding='utf-8', newline='\n') as stream:
            stream.write('word\tpinyin\tcoveredBy\n')
            for word, pinyin, covering in duplicate_rows:
                stream.write(f'{word}\t{pinyin}\t{covering}\n')
        rows[pid] = {
            'label': package['label'], 'tier': package['tier'],
            'entries': len(kept_rows) + len(duplicate_rows),
            'kept': kept,
            'coveredByHigherTier': len(duplicate_rows),
            'coveredBy': dict(sorted(duplicates.items())),
            'sameWordOtherReadingKept': same_word_other_reading,
            'removalRatio': round(len(duplicate_rows) / (kept + len(duplicate_rows)), 4)
            if kept or duplicate_rows else 0.0,
        }
        print(json.dumps({pid: rows[pid]}, ensure_ascii=False), flush=True)

    totals = {
        'entriesBefore': sum(row['entries'] for row in rows.values()),
        'entriesAfter': sum(row['kept'] for row in rows.values()),
        'removed': sum(row['coveredByHigherTier'] for row in rows.values()),
    }
    payload = {
        'generatedAt': datetime.datetime.now().astimezone().isoformat(timespec='seconds'),
        'policy': 'advisory only; shipped packs stay standalone (see pack READMEs)',
        'tiers': {str(tier): label for tier, label in TIER_LABELS.items()},
        'packages': rows,
        'totals': totals,
    }
    write_json(output / 'dedupe-plan.json', payload)

    lines = ['## 跨包去重方案（建议，不修改已发布包）', '',
             '规则：仅当「词+拼音」完全相同且被更高优先级包覆盖时才列为可删除；',
             '同词不同音保留并单独计数。', '',
             '| 包 | 层 | 条目 | 保留 | 可删（被高层覆盖） | 占比 | 覆盖来源 | 同词异音保留 |',
             '|---|---:|---:|---:|---:|---:|---|---:|']
    for pid, row in rows.items():
        sources = '、'.join(f'{name} {count}' for name, count in row['coveredBy'].items()) or '—'
        lines.append(f'| {row["label"]} | {row["tier"]} | {row["entries"]} | {row["kept"]} | '
                     f'{row["coveredByHigherTier"]} | {row["removalRatio"]:.1%} | {sources} | '
                     f'{row["sameWordOtherReadingKept"]} |')
    lines += ['', f'合计：{totals["entriesBefore"]} → {totals["entriesAfter"]}，可删 {totals["removed"]} 条。',
              '', '层级：' + '；'.join(f'{tier}={label}' for tier, label in TIER_LABELS.items())]
    (output / 'dedupe-plan.md').write_text('\n'.join(lines) + '\n', encoding='utf-8')
    return payload


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--repo', type=Path, required=True)
    parser.add_argument('--work', type=Path)
    parser.add_argument('--t7', type=Path)
    parser.add_argument('--sogou-v3-txt', type=Path)
    parser.add_argument('--dump-dir', type=Path, required=True)
    parser.add_argument('--libime')
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    packages = default_packages(args.repo, args.t7, args.work, args.sogou_v3_txt)
    payload = plan(packages, args.dump_dir, args.output, args.libime)
    print(json.dumps(payload['totals'], ensure_ascii=False, indent=2))


if __name__ == '__main__':
    main()
