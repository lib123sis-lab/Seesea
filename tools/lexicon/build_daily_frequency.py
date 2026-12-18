#!/usr/bin/env python3
"""Build a daily dictionary with a small, pronunciation-specific frequency prior."""
import argparse
import hashlib
import json
import math
from pathlib import Path

REVISION = 'da1fbe602e38f26db846fa10120ee64c2b0324c0'
SOURCE_URL = f'https://github.com/iDvel/rime-ice/blob/{REVISION}/cn_dicts/base.dict.yaml'
FORMULA = '0.3 * ln(1 + upstream_weight) / ln(1 + maximum_upstream_weight)'


def read_daily(path):
    pairs = []
    seen = set()
    for line_number, line in enumerate(path.read_text(encoding='utf-8').splitlines(), 1):
        fields = line.split()
        if len(fields) != 3:
            raise ValueError(f'{path}:{line_number}: expected exactly three fields')
        word, pinyin, score = fields
        try:
            value = float(score)
        except ValueError as exc:
            raise ValueError(f'{path}:{line_number}: invalid score') from exc
        if not math.isfinite(value):
            raise ValueError(f'{path}:{line_number}: invalid score')
        pair = (word, pinyin)
        if pair in seen:
            raise ValueError(f'{path}:{line_number}: duplicate word and pinyin')
        seen.add(pair)
        pairs.append(pair)
    if not pairs:
        raise ValueError(f'{path}: no entries')
    return pairs


def read_rime(raw):
    weights = {}
    for line in raw.decode('utf-8').splitlines():
        fields = line.split('\t')
        if len(fields) != 3:
            continue
        word, pinyin, weight = (field.strip() for field in fields)
        if not word or not pinyin or not weight.isascii() or not weight.isdecimal():
            continue
        value = int(weight)
        if value <= 0:
            continue
        key = (word, "'".join(pinyin.split()))
        weights[key] = max(weights.get(key, 0), value)
    if not weights:
        raise ValueError('Rime source contains no positive integer weights')
    return weights


def build(daily_source, rime_source, output_dir):
    pairs = read_daily(daily_source)
    raw = rime_source.read_bytes()
    weights = read_rime(raw)
    maximum = max(weights.values())
    rows = []
    adjusted = []
    for word, pinyin in pairs:
        upstream = weights.get((word, pinyin))
        score = 0.0
        if len(word) >= 4 and upstream is not None:
            score = 0.3 * math.log1p(upstream) / math.log1p(maximum)
            adjusted.append({'word': word, 'pinyin': pinyin, 'sourceWeight': upstream, 'nativeAdjustment': score})
        rows.append(f'{word} {pinyin} {score:.8f}\n')
    policy = {'source': SOURCE_URL, 'sourceRevision': REVISION,
              'sourceSha256': hashlib.sha256(raw).hexdigest(), 'license': 'GPL-3.0',
              'dailySourceSha256': hashlib.sha256(daily_source.read_bytes()).hexdigest(),
              'maxSourceWeight': maximum, 'entries': len(pairs),
              'matched': sum(pair in weights for pair in pairs), 'adjusted': len(adjusted),
              'maxAdjustment': 0.3, 'formula': FORMULA,
              'description': 'Weak domain prior, not observed usage counts; words shorter than four characters remain neutral.',
              'weights': adjusted}
    output_dir.mkdir(parents=True, exist_ok=True)
    (output_dir / 'daily-cn.txt').write_bytes(''.join(rows).encode('utf-8'))
    (output_dir / 'frequency-policy.json').write_bytes((json.dumps(policy, ensure_ascii=False, indent=2) + '\n').encode('utf-8'))
    return policy


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--daily-source', type=Path, required=True)
    parser.add_argument('--rime-source', type=Path, required=True)
    parser.add_argument('--output-dir', type=Path, required=True)
    args = parser.parse_args()
    build(args.daily_source, args.rime_source, args.output_dir)


if __name__ == '__main__':
    main()
