#!/usr/bin/env python3
"""Report cross-package overlap for the T7b lexicon review.

Builds two matrices over every shipped (and candidate) dictionary pack:

* word level -- the same Han string, regardless of reading;
* pair level -- the same word *and* the same normalised pinyin, which is the
  key libime actually stores.

Then simulates priority-ordered deduplication (rime > 专业/百科 > 通用 > wiki)
and reports, per package, how many pairs are already covered by a strictly
higher tier and how many are genuinely new.

Counts are computed on 64-bit blake2b digests so that a twelve-package matrix
including the three wiki dumps (up to 1.67M entries) fits in memory.

Run inside WSL (or any Linux box) with ``--dump-dir /root/lexdump``: writing
1.6M-line libime dumps over the /mnt/c 9p mount is orders of magnitude slower
than writing them to the Linux filesystem.

Outputs are JSON plus a Markdown fragment; nothing is modified.
"""
from __future__ import annotations

import argparse
import collections
import datetime
import json
from pathlib import Path

from lexicon_common import (TIER_LABELS, default_packages, load_package,
                            normalize_pinyin, normalize_word, stable_hash, write_json)

SHORT = {
    'rime': 'rime', 'thuocl': 'thuocl', 'professional': 'prof',
    'games': 'games', 'music': 'music', 'hotwords': 'hotw',
    'dialect': 'dial', 'sogou-v2': 'sogv2', 'sogou-v3': 'sogv3',
    'zhwiki': 'wiki', 'zhwikisource': 'wsrc', 'zhwiktionary': 'wikt',
}


def scan(packages, dump_dir, binary=None):
    records = {}
    for package in packages:
        pairs = set()
        words = set()
        lengths = collections.Counter()
        raw_lines = 0
        for word, pinyin, _score in load_package(package, dump_dir, binary):
            word = normalize_word(word)
            pinyin = normalize_pinyin(pinyin)
            raw_lines += 1
            pairs.add(stable_hash(word + '\x1f' + pinyin))
            words.add(stable_hash(word))
            lengths[len(word)] += 1
        records[package['id']] = {
            'label': package['label'], 'tier': package['tier'],
            'entries': len(pairs), 'rawLines': raw_lines,
            'uniqueWords': len(words), 'lengths': lengths,
            'pairs': pairs, 'words': words,
        }
        print(f'{package["id"]}: {len(pairs)} pairs / {len(words)} words', flush=True)
    return records


def build_matrices(records):
    ids = list(records)
    words = {row: {col: len(records[row]['words'] & records[col]['words']) for col in ids} for row in ids}
    pairs = {row: {col: len(records[row]['pairs'] & records[col]['pairs']) for col in ids} for row in ids}
    return ids, words, pairs


def simulate(records):
    """Dedupe strictly against higher tiers; keep same-tier packs untouched."""
    covered_pairs = set()
    covered_words = set()
    rows = {}
    for tier in sorted({record['tier'] for record in records.values()}):
        tier_ids = [pid for pid, record in records.items() if record['tier'] == tier]
        staged_pairs = set()
        staged_words = set()
        for pid in tier_ids:
            record = records[pid]
            duplicate_pairs = len(record['pairs'] & covered_pairs)
            duplicate_words = len(record['words'] & covered_words)
            rows[pid] = {
                'tier': tier,
                'entries': record['entries'],
                'uniqueWords': record['uniqueWords'],
                'duplicatePairsVsHigherTiers': duplicate_pairs,
                'newPairsAfterDedupe': record['entries'] - duplicate_pairs,
                'wordLevelOverlapVsHigherTiers': duplicate_words,
                'pairDuplicateRatio': round(duplicate_pairs / record['entries'], 4) if record['entries'] else 0.0,
            }
            staged_pairs |= record['pairs']
            staged_words |= record['words']
        covered_pairs |= staged_pairs
        covered_words |= staged_words
    totals = {
        'entriesBefore': sum(row['entries'] for row in rows.values()),
        'entriesAfterCrossPackDedupe': sum(row['newPairsAfterDedupe'] for row in rows.values()),
    }
    totals['removedPairs'] = totals['entriesBefore'] - totals['entriesAfterCrossPackDedupe']
    return rows, totals


def markdown_matrix(title, ids, matrix):
    header = '| |' + '|'.join(SHORT[pid] for pid in ids) + '|'
    rule = '|---|' + '|'.join('---:' for _ in ids) + '|'
    lines = [f'### {title}', '', header, rule]
    for row in ids:
        cells = [str(matrix[row][col]) for col in ids]
        lines.append(f'| **{SHORT[row]}** |' + '|'.join(cells) + '|')
    lines.append('')
    return lines


def render(results):
    ids = results['ids']
    packages = results['packages']
    rows = results['dedupe']
    lines = ['## 跨包重叠矩阵', '',
             '统计口径：词级 = 汉字串相同；条目级 = 词+拼音归一化后相同（撇号连接、去声调、ü→v）。',
             '同一矩阵对角线是包内去重后的条目数。', '']
    lines += markdown_matrix('词级重叠（唯一词交集）', ids, results['wordMatrix'])
    lines += markdown_matrix('条目级重叠（词+拼音交集）', ids, results['pairMatrix'])
    lines += ['图例：' + '，'.join(f'{SHORT[pid]}={packages[pid]["label"]}' for pid in ids), '']
    lines += ['### 去重模拟（严格对更高优先级包去重，同层互不去重）', '',
              '| 包 | 层 | 条目 | 唯一词 | 与更高层重复条目 | 去重后新增 | 重复占比 | 词级重叠（不同读音） |',
              '|---|---:|---:|---:|---:|---:|---:|---:|']
    for pid in ids:
        row = rows[pid]
        lines.append(f'| {packages[pid]["label"]} | {row["tier"]} | {row["entries"]} | {row["uniqueWords"]} | '
                     f'{row["duplicatePairsVsHigherTiers"]} | {row["newPairsAfterDedupe"]} | '
                     f'{row["pairDuplicateRatio"]:.1%} | {row["wordLevelOverlapVsHigherTiers"]} |')
    totals = results['totals']
    lines += ['', f'合计：去重前 {totals["entriesBefore"]} 条，对更高层去重后 '
                  f'{totals["entriesAfterCrossPackDedupe"]} 条，被覆盖 {totals["removedPairs"]} 条。',
              '', '层级：' + '；'.join(f'{tier}={label}' for tier, label in TIER_LABELS.items())]
    return '\n'.join(lines) + '\n'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--repo', type=Path, required=True, help='repo-v058 root')
    parser.add_argument('--work', type=Path, help='work root (defaults to repo parent)')
    parser.add_argument('--t7', type=Path, help='lexicon-t7 root')
    parser.add_argument('--sogou-v3-txt', type=Path, help='candidate sogou-v3 source text')
    parser.add_argument('--dump-dir', type=Path, required=True)
    parser.add_argument('--libime')
    parser.add_argument('--output-json', type=Path, required=True)
    parser.add_argument('--output-md', type=Path)
    args = parser.parse_args()

    packages = default_packages(args.repo, args.t7, args.work, args.sogou_v3_txt)
    records = scan(packages, args.dump_dir, args.libime)
    ids, word_matrix, pair_matrix = build_matrices(records)
    dedupe, totals = simulate(records)

    payload = {
        'generatedAt': datetime.datetime.now().astimezone().isoformat(timespec='seconds'),
        'normalization': "word exact; pinyin lower-cased, tones stripped, ü/u: -> v, syllables joined with apostrophe",
        'ids': ids,
        'shortIds': {pid: SHORT[pid] for pid in ids},
        'packages': {pid: {'label': record['label'], 'tier': record['tier'],
                           'entries': record['entries'], 'rawLines': record['rawLines'],
                           'uniqueWords': record['uniqueWords'],
                           'lengthHistogram': {str(n): c for n, c in sorted(record['lengths'].items())}}
                     for pid, record in records.items()},
        'wordMatrix': word_matrix,
        'pairMatrix': pair_matrix,
        'dedupe': dedupe,
        'totals': totals,
    }
    write_json(args.output_json, payload)
    if args.output_md:
        args.output_md.parent.mkdir(parents=True, exist_ok=True)
        args.output_md.write_text(render(payload), encoding='utf-8')
    print(json.dumps({'totals': totals,
                      'dedupe': {pid: rows['pairDuplicateRatio'] for pid, rows in dedupe.items()}},
                     ensure_ascii=False, indent=2))


if __name__ == '__main__':
    main()
