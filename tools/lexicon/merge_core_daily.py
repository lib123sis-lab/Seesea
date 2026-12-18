#!/usr/bin/env python3
"""Merge the daily subset into a converter-exported core, without duplicate readings."""
import argparse
import json
import math
from pathlib import Path


def records(text):
    result = {}
    for line in text.splitlines():
        if not line.strip():
            continue
        word, reading, raw = line.split()
        score = float(raw)
        if not math.isfinite(score):
            raise ValueError('non-finite dictionary weight')
        key = (word, reading)
        result[key] = max(score, result.get(key, score))
    return result


def merge(base_text, daily_text):
    base, daily = records(base_text), records(daily_text)
    merged = dict(base)
    for pair, score in daily.items():
        merged[pair] = max(score, merged.get(pair, score))
    return merged, {'baseEntries': len(base), 'dailyEntries': len(daily),
                    'overlap': len(base.keys() & daily.keys()), 'mergedEntries': len(merged),
                    'weightedDaily': sum(value > 0 for value in daily.values())}


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--base', type=Path, required=True)
    parser.add_argument('--daily', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--phrases', type=Path, required=True)
    args = parser.parse_args()
    daily_text = args.daily.read_text(encoding='utf-8')
    combined, report = merge(args.base.read_text(encoding='utf-8'), daily_text)
    args.output.write_text(''.join(f'{w} {p} {score:.9g}\n' for (w, p), score in combined.items()),
                           encoding='utf-8', newline='\n')
    args.phrases.write_text(''.join(w + '\n' for w in dict.fromkeys(w for w, p in records(daily_text))),
                           encoding='utf-8', newline='\n')
    print(json.dumps(report))
