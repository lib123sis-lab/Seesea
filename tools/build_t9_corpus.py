#!/usr/bin/env python3
"""Build the shared 1M-word corpus for t9-index/t9-full/t9-all.

Sources are merged in priority order (modern core first, then hotwords, idioms,
places/brands, and finally the broad sogou export).  Only Han words of 2..10
characters with a valid apostrophe-separated pinyin survive; the result is
deduplicated by word and capped at --max-words so every downstream table sees
exactly the same vocabulary.

Output format: `word<TAB>pinyin<TAB>score` (score is kept from the winning
source; sogou exports use a neutral -10).
"""
from __future__ import annotations

import argparse
import json
import os
import re
import sys
from collections import Counter

HAN = re.compile(r"^[\u4e00-\u9fff]+$")
SYLLABLE = re.compile(r"^[a-z]+$")

DEFAULT_SOURCES = [
    ("modern", 1, ["lexicon-t7/modern-cn-v3.txt"]),
    ("hotwords", 2, ["dictionary-private-source-20261023/sogou-import-test/official-hotwords.txt"]),
    ("idioms", 3, ["dictionary-resources-20261024/sogou-v2/package/source/sogou-idioms.txt"]),
    ("places", 4, ["dictionary-resources-20261024/sogou-v2/package/source/sogou-places.txt"]),
    ("finance", 5, ["dictionary-resources-20261024/sogou-v2/package/source/sogou-finance.txt"]),
    ("festival", 6, ["dictionary-resources-20261024/sogou-v2/package/source/sogou-festival.txt"]),
    ("sogou", 7, ["lexicon-t7/out/sogou-v3/source/sogou-cn.txt",
                  "lexicon-t7/out/sogou-v3-ext/sogou-extended.txt"]),
    ("thuocl", 8, ["t9-sources/thuocl-cn.txt"]),
    ("wiki", 9, ["lexicon-t7/analysis/dedupe/zhwiki.kept.txt"]),
]


def parse(path, max_len=10):
    with open(path, "r", encoding="utf-8", errors="ignore") as handle:
        for line in handle:
            parts = line.split()
            if len(parts) < 2:
                continue
            word, pinyin = parts[0], parts[1].replace("u:", "v")
            if not HAN.match(word) or not (2 <= len(word) <= max_len):
                continue
            syllables = [s for s in pinyin.split("'") if s]
            if not syllables or not all(SYLLABLE.match(s) for s in syllables):
                continue
            try:
                score = float(parts[2]) if len(parts) > 2 else 0.0
            except ValueError:
                score = 0.0
            yield word, "'".join(syllables), score


def main(argv=None):
    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    workspace = os.path.dirname(root)
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", default=os.path.join(workspace, "work", "t9-corpus.txt"))
    parser.add_argument("--stats", default=os.path.join(workspace, "work", "t9-corpus.stats.json"))
    parser.add_argument("--max-words", type=int, default=1_000_000)
    parser.add_argument("--max-len", type=int, default=10)
    parser.add_argument("--curated", default=os.path.join(root, "tools", "t9_curated.tsv"))
    args = parser.parse_args(argv)

    chosen = {}
    counts = Counter()
    order = []
    for name, priority, files in DEFAULT_SOURCES:
        added = 0
        for rel in files:
            path = os.path.join(workspace, rel) if not os.path.isabs(rel) else rel
            if not os.path.exists(path):
                print(f"skip missing source: {path}", file=sys.stderr)
                continue
            for word, pinyin, score in parse(path, args.max_len):
                if word in chosen:
                    continue
                chosen[word] = (pinyin, score, name)
                order.append((priority, len(word), word))
                added += 1
                if len(chosen) >= args.max_words:
                    break
            if len(chosen) >= args.max_words:
                break
        counts[name] = added
        if len(chosen) >= args.max_words:
            break

    # Curated words are always kept, with score 1000 so they win every ranking.
    curated = 0
    if os.path.exists(args.curated):
        with open(args.curated, "r", encoding="utf-8") as handle:
            for line in handle:
                parts = line.rstrip("\n").split("\t")
                if len(parts) < 2 or line.startswith("#"):
                    continue
                word, pinyin = parts[0].strip(), parts[1].strip().replace("u:", "v")
                if not HAN.match(word) or not (2 <= len(word) <= args.max_len):
                    continue
                syllables = [s for s in pinyin.split("'") if s]
                if not syllables or not all(SYLLABLE.match(s) for s in syllables):
                    continue
                chosen[word] = ("'".join(syllables), 1000.0, "curated")
                curated += 1
    counts["curated"] = curated

    os.makedirs(os.path.dirname(args.out), exist_ok=True)
    with open(args.out, "w", encoding="utf-8", newline="\n") as handle:
        for word in sorted(chosen):
            pinyin, score, _ = chosen[word]
            handle.write(f"{word}\t{pinyin}\t{score:.3f}\n")

    stats = {
        "out": os.path.relpath(args.out, workspace),
        "words": len(chosen),
        "maxWords": args.max_words,
        "sources": dict(counts),
        "lenDist": dict(sorted(Counter(len(w) for w in chosen).items())),
    }
    with open(args.stats, "w", encoding="utf-8", newline="\n") as handle:
        json.dump(stats, handle, ensure_ascii=False, indent=2)
        handle.write("\n")
    print(json.dumps(stats, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
