#!/usr/bin/env python3
"""Build the jieba part-of-speech table used by the ranking layer.

Input:  ../work/lexicon-t7/jieba-dict.txt (fxsjy/jieba dict.txt, MIT), one
        `word freq pos` row per line.
Output: app/src/main/assets/ranking/jieba-pos.tsv, first line a version comment.

Only CJK words of 1..6 characters are kept, sorted by jieba frequency, capped at
--max-words (default 40000) so the asset stays below the 1.5 MB budget.

Usage:
  python tools/gen_jieba_pos.py --check
  python tools/gen_jieba_pos.py --write
"""

import argparse
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DEFAULT_SOURCE = os.path.join(ROOT, "..", "lexicon-t7", "jieba-dict.txt")
DEFAULT_OUT = os.path.join(ROOT, "app", "src", "main", "assets", "ranking", "jieba-pos.tsv")
HEADER = "# jieba-pos v1: word<TAB>pos<TAB>freq, top {count} CJK words (source: fxsjy/jieba dict.txt, MIT)"
CJK = lambda ch: "\u4e00" <= ch <= "\u9fff"
POS_RE = set("n v a d m q r p c u t f s b z e y o i j g l k h x w".split())


def render(source, max_words):
    rows = []
    with open(source, encoding="utf-8") as handle:
        for line in handle:
            parts = line.split()
            if len(parts) < 3:
                continue
            word, freq_text, pos = parts[0], parts[1], parts[2]
            if not 1 <= len(word) <= 6 or not all(CJK(ch) for ch in word):
                continue
            try:
                freq = int(freq_text)
            except ValueError:
                continue
            if freq <= 0:
                continue
            rows.append((word, freq, pos))
    rows.sort(key=lambda row: (-row[1], row[0]))
    rows = rows[:max_words]
    lines = [HEADER.format(count=len(rows))]
    lines.extend(f"{word}\t{pos}\t{freq}" for word, freq, pos in rows)
    return "\n".join(lines) + "\n", len(rows)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", default=DEFAULT_SOURCE)
    parser.add_argument("--out", default=DEFAULT_OUT)
    parser.add_argument("--max-words", type=int, default=40000)
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--check", action="store_true")
    group.add_argument("--write", action="store_true")
    args = parser.parse_args()

    if not os.path.isfile(args.source):
        print(f"missing source: {args.source}")
        return 1
    text, count = render(args.source, args.max_words)
    if args.write:
        os.makedirs(os.path.dirname(args.out), exist_ok=True)
        with open(args.out, "w", encoding="utf-8", newline="\n") as handle:
            handle.write(text)
        print(f"jieba-pos: {count} words -> {os.path.relpath(args.out, ROOT)}")
        return 0
    try:
        with open(args.out, encoding="utf-8") as handle:
            current = handle.read()
    except FileNotFoundError:
        print(f"MISSING: {args.out}")
        return 1
    if current != text:
        print(f"STALE: {os.path.relpath(args.out, ROOT)} differs from generator output; run --write")
        return 1
    print(f"OK: {count} jieba rows match generator")
    return 0


if __name__ == "__main__":
    sys.exit(main())
