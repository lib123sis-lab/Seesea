#!/usr/bin/env python3
"""Apply `tools/t9_curated.tsv` pins to an existing `t9-all.txt` without a
full corpus rebuild.

`gen_t9_all.py` regenerates the whole table from the corpus sources.  Some
rebuilds (the 2.66M / cap40 table) also carry words that only exist in the
shipped `work/t9-all.txt` (wiki-mined additions), so re-running the generator
would drop them.  This tool keeps every existing bucket order and only:

  * moves curated words to the head of their full-pinyin key, in curated rank
    order (`-score`, then word) — exactly what `gen_t9_all.py` does for pins;
  * inserts curated words that are missing from the table;
  * adds the optional 4th-column alias keys (`--curated` column 4), e.g. the
    mistyped `gaoxinngjian` code `426946645426` for `高行健`;
  * re-applies `--max-per-key` (default 40) and writes keys sorted bytewise.

Usage:
  python tools/apply_t9_curated.py --check
  python tools/apply_t9_curated.py
"""

import argparse
import hashlib
import os
import sys
from collections import OrderedDict

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from gen_t9_all import WEIGHT_STEP, WEIGHT_TOP, key_for, load_curated  # noqa: E402

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def read_table(path):
    table = OrderedDict()
    with open(path, "r", encoding="utf-8") as handle:
        for raw in handle:
            line = raw.rstrip("\n")
            if not line or line.startswith("#"):
                continue
            if "=" not in line:
                continue
            key, value = line.split("=", 1)
            table[key] = [w for w in value.split("|") if w]
    return table


def render(table, max_per_key):
    lines = []
    for key in sorted(table):
        words = table[key][:max_per_key]
        if words:
            lines.append(key + "=" + "|".join(words))
    return "\n".join(lines) + "\n"


def apply(table, curated, max_per_key, stats, min_word_len=2):
    by_key = {}
    for word, syllables, score, extras in curated:
        # Single-character curated rows belong to ninekey/t9-chars.tsv, not the
        # full-pinyin table (gen_t9_all.py skips them the same way, aliases too).
        if len(word) < min_word_len:
            continue
        key = key_for(syllables)
        if key is None:
            continue
        by_key.setdefault(key, []).append((word, score, extras))

    touched = set()
    for key, entries in by_key.items():
        existing = table.get(key, [])
        pinned = [w for w, _, _ in sorted(entries, key=lambda e: (-e[1], e[0]))]
        rest = [w for w in existing if w not in pinned]
        merged = pinned + [w for w in rest if w not in pinned]
        if merged[:max_per_key] != existing[:max_per_key] or key not in table:
            touched.add(key)
        table[key] = merged
        for word, _, extras in entries:
            for alias in extras:
                if alias == key or len(alias) < 2 or not alias.isdigit():
                    continue
                alias_words = table.get(alias, [])
                if word not in alias_words:
                    table[alias] = [word] + alias_words
                    touched.add(alias)
    stats["keys_touched"] = len(touched)
    stats["curated_keys"] = len(by_key)
    return table


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--txt", default=os.path.join(ROOT, "work", "t9-all.txt"))
    parser.add_argument("--curated", default=os.path.join(ROOT, "tools", "t9_curated.tsv"))
    parser.add_argument("--out", default=None, help="defaults to --txt")
    parser.add_argument("--max-per-key", type=int, default=40)
    parser.add_argument("--check", action="store_true", help="compare against --txt, do not write")
    parser.add_argument("--weights", default="",
                        help="also rewrite the ordinal weights tsv (key<TAB>word<TAB>weight)")
    args = parser.parse_args(argv)

    out = args.out or args.txt
    original = read_table(args.txt)
    curated = load_curated(args.curated)
    stats = {}
    table = apply(dict(original), curated, args.max_per_key, stats)
    text = render(table, args.max_per_key)
    digest = hashlib.sha256(text.encode("utf-8")).hexdigest()
    words = sum(len(v[: args.max_per_key]) for v in table.values())
    print(f"t9-curated apply: {len(table)} keys / {words} words / {len(text.encode('utf-8'))} B "
          f"sha256 {digest}")
    print(f"curated: {len(curated)} entries, {stats.get('curated_keys', 0)} keys pinned, "
          f"{stats.get('keys_touched', 0)} buckets changed")

    if args.check:
        current = open(out, "r", encoding="utf-8").read()
        if current != text:
            print(f"stale: {os.path.relpath(out, ROOT)} differs "
                  f"(disk {len(current.encode('utf-8'))} B, expected {len(text.encode('utf-8'))} B)",
                  file=sys.stderr)
            return 1
        print("t9-all.txt already carries the curated pins")
        return 0

    with open(out, "w", encoding="utf-8", newline="\n") as handle:
        handle.write(text)
    if args.weights:
        # gen_t9_all.py derives weights from the final rank only, so the file can
        # be regenerated from the patched table without re-scoring the corpus.
        lines = []
        for key in sorted(table):
            for rank, word in enumerate(table[key][: args.max_per_key]):
                weight = max(0, WEIGHT_TOP - rank * WEIGHT_STEP)
                lines.append(f"{key}\t{word}\t{weight}")
        with open(args.weights, "w", encoding="utf-8", newline="\n") as handle:
            handle.write("\n".join(lines) + "\n")
        print(f"weights: {len(lines)} entries -> {os.path.relpath(args.weights, ROOT)}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
