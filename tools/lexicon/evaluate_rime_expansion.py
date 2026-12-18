#!/usr/bin/env python3
"""Offline sanity evaluation for a merged pinyin dictionary.

Compares a baseline libime text dictionary with an expanded one:

* 200 pinyin strings whose target word is only present in the expanded dictionary
  (top-1/top-5 reachability, previously unreachable);
* 200 pinyin strings from the baseline (top-1 stability).

The ranking proxy is the dictionary weight order (descending), which matches how
libime orders candidates with equal context. It is not a substitute for on-device
typing tests, but it catches merge regressions cheaply.
"""
import argparse
import json
import random
from pathlib import Path


def load(path):
    index = {}
    order = []
    for line in path.read_text(encoding="utf-8").splitlines():
        if not line.strip():
            continue
        word, pinyin, weight = line.rsplit(maxsplit=2)
        index.setdefault(pinyin, []).append((float(weight), len(order), word))
        order.append(word)
    for rows in index.values():
        rows.sort(key=lambda row: (-row[0], row[1]))
    return index


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--baseline", type=Path, required=True)
    parser.add_argument("--expanded", type=Path, required=True)
    parser.add_argument("--samples", type=int, default=200)
    parser.add_argument("--seed", type=int, default=20261117)
    parser.add_argument("--out", type=Path)
    args = parser.parse_args()

    baseline = load(args.baseline)
    expanded = load(args.expanded)
    baseline_words = {word for rows in baseline.values() for _, _, word in rows}

    added = {}
    for pinyin, rows in expanded.items():
        for _, _, word in rows:
            if word not in baseline_words:
                added.setdefault(word, pinyin)

    random.seed(args.seed)
    added_words = sorted(added)
    added_sample = random.sample(added_words, min(args.samples, len(added_words)))
    top1 = top5 = old_hit = 0
    for word in added_sample:
        pinyin = added[word]
        rows = expanded[pinyin]
        rank = next(i for i, (_, _, text) in enumerate(rows) if text == word) + 1
        top1 += rank == 1
        top5 += rank <= 5
        old_hit += any(text == word for _, _, text in baseline.get(pinyin, []))

    baseline_sample = random.sample(sorted(baseline), min(args.samples, len(baseline)))
    unchanged = sum(1 for pinyin in baseline_sample if baseline[pinyin][0][2] == expanded[pinyin][0][2])

    report = {
        "baselinePinyinKeys": len(baseline),
        "expandedPinyinKeys": len(expanded),
        "addedWords": len(added),
        "addedSample": len(added_sample),
        "addedTop1": top1,
        "addedTop5": top5,
        "addedPresentInBaseline": old_hit,
        "baselineTop1Unchanged": unchanged,
        "baselineSample": len(baseline_sample),
    }
    print(json.dumps(report, ensure_ascii=False))
    if args.out:
        args.out.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
