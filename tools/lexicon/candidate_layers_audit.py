#!/usr/bin/env python3
"""Distinguish libime Pinyin ranking from Fcitx custom-phrase rules.

The libime PinyinContext host probe does not load Fcitx customphrase rules.
This tool never guesses an Android-visible first candidate, modifies a lexicon,
or prints a user's complete private customphrase file.
"""
from __future__ import annotations
import argparse
import json
import math
from pathlib import Path
import re
from typing import Any

PHRASE = re.compile(r'^([a-z]+),(-?[1-9][0-9]*)=(.+)$')
MAX_INPUT = 12 * 1024 * 1024


def load_native(path: Path, query: str, target: str) -> dict[str, Any]:
    if path.stat().st_size > MAX_INPUT:
        raise ValueError('native ranking file too large')
    matching: dict[int, tuple[str, float]] = {}
    for number, line in enumerate(path.read_text(encoding='utf-8-sig').splitlines(), 1):
        if not line.strip() or line.startswith('#'):
            continue
        fields = line.split('\t')
        if len(fields) != 4:
            raise ValueError(f'invalid native TSV at line {number}')
        code, raw_rank, phrase, raw_score = fields
        if not re.fullmatch(r'[1-9][0-9]*', raw_rank):
            raise ValueError(f'invalid rank at line {number}')
        try:
            score = float(raw_score)
        except ValueError as e:
            raise ValueError(f'invalid score at line {number}') from e
        if not math.isfinite(score):
            raise ValueError(f'non-finite score at line {number}')
        if code != query:
            continue
        rank = int(raw_rank)
        if rank in matching:
            raise ValueError(f'conflicting native rank {rank}')
        matching[rank] = (phrase, score)
    if not matching:
        return {'observed': False, 'target_rank': None, 'top_candidate': None,
                'score_gap_from_first': None, 'recorded_candidates': 0}
    first = matching.get(1)
    if first is None:
        raise ValueError('native rank trace missing first candidate')
    targets = [(r, score) for r, (word, score) in matching.items() if word == target]
    best = min(targets, key=lambda pair: pair[0]) if targets else None
    return {'observed': True, 'target_rank': best[0] if best else None,
            'top_candidate': first[0],
            'score_gap_from_first': round(first[1] - best[1], 6) if best else None,
            'recorded_candidates': len(matching)}


def load_customphrase(path: Path, query: str, target: str) -> dict[str, Any]:
    if path.stat().st_size > MAX_INPUT:
        raise ValueError('customphrase file too large')
    matching: list[tuple[int, bool]] = []
    target_orders: list[int] = []
    for line in path.read_text(encoding='utf-8-sig').splitlines():
        if not line or line.lstrip().startswith(('#', ';')):
            continue
        m = PHRASE.fullmatch(line)
        if not m or m.group(1) != query:
            continue
        order = int(m.group(2))
        is_target = m.group(3) == target
        matching.append((order, is_target))
        if is_target:
            target_orders.append(order)
    enabled = [rank for rank, _ in matching if rank > 0]
    return {'target_orders': target_orders, 'enabled_same_key_rules': len(enabled),
            'order_one_collisions': enabled.count(1) > 1,
            'target_has_enabled_order_one': 1 in target_orders}


def audit(native: Path, customphrase: Path, query: str, target: str) -> dict[str, Any]:
    if not re.fullmatch('[a-z]{1,32}', query):
        raise ValueError('query must be an ASCII lowercase pinyin code')
    if not target or len(target) > 60:
        raise ValueError('target length out of range')
    n = load_native(native, query, target)
    c = load_customphrase(customphrase, query, target)
    return {'query': query, 'target': target,
            'native_libime_probe': n, 'bundled_customphrase_rules': c,
            'android_final_candidate_rank': None,
            'final_rank_verified': False,
            'reason': ('Native PinyinContext does not load Fcitx customphrase/user history. '
                       'Customphrase order is a separate source; verify combined Fcitx UI '
                       'on an actual engine and account for user overrides before claiming rank 1.'),
            'production_files_modified': False}


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--native', type=Path, required=True)
    parser.add_argument('--customphrase', type=Path, required=True)
    parser.add_argument('--query', default='kbky')
    parser.add_argument('--target', default='可不可以')
    args = parser.parse_args()
    print(json.dumps(audit(args.native, args.customphrase, args.query, args.target),
                     ensure_ascii=False, indent=2))


if __name__ == '__main__':
    main()
