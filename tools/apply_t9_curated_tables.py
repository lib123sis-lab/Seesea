#!/usr/bin/env python3
"""Pin curated words into the shipped t9-full/t9-index text tables.

The full/index tables were generated from corpora that are not all available in
this checkout (`sogou-v3-ext/sogou-extended.txt` is gone), so re-running
gen_t9_index.py would shrink the tables.  This script instead applies the
curated list as a *pin*: every curated word is moved to the head of its bucket
in both tables (curated rank order), buckets are capped like the generator, and
nothing else changes.

Usage:
  python tools/apply_t9_curated_tables.py --check
  python tools/apply_t9_curated_tables.py
"""

import argparse
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from gen_t9_all import MAX_KEY_DIGITS, key_for, load_curated  # noqa: E402
from gen_t9_index import digits_for  # noqa: E402

ASSETS = os.path.join("app", "src", "main", "assets", "usr", "share", "fcitx5", "pinyin")
MAX_ENTRIES = 32


def read_pairs(path):
    header = None
    buckets = {}
    with open(path, "r", encoding="utf-8") as handle:
        for raw in handle:
            line = raw.rstrip("\n")
            if not line:
                continue
            if line.startswith("#"):
                header = header or line
                continue
            key, value = line.split("=", 1)
            parts = value.split("|")
            buckets[key] = [(parts[i], parts[i + 1]) for i in range(0, len(parts) - 1, 2)]
    return header, buckets


def read_words(path):
    header = None
    buckets = {}
    with open(path, "r", encoding="utf-8") as handle:
        for raw in handle:
            line = raw.rstrip("\n")
            if not line:
                continue
            if line.startswith("#"):
                header = header or line
                continue
            key, value = line.split("=", 1)
            buckets[key] = value.split("|")
    return header, buckets


def write_pairs(path, header, buckets):
    with open(path, "w", encoding="utf-8", newline="\n") as handle:
        handle.write(header + "\n")
        for key in sorted(buckets):
            entries = buckets[key]
            body = "|".join(word + "|" + pinyin for word, pinyin in entries)
            handle.write(key + "=" + body + "\n")


def write_words(path, header, buckets):
    with open(path, "w", encoding="utf-8", newline="\n") as handle:
        handle.write(header + "\n")
        for key in sorted(buckets):
            handle.write(key + "=" + "|".join(buckets[key]) + "\n")


def curated_entries(path):
    """word -> (order, score, [full keys], [index keys])."""
    table = {}
    order = 0
    for word, syllables, score, extras in load_curated(path):
        full_keys = []
        primary = key_for(syllables)
        if primary:
            full_keys.append(primary)
        initials = digits_for("".join(s[0] for s in syllables))
        index_keys = [initials] if initials else []
        for extra in extras:
            if len(extra) <= MAX_KEY_DIGITS:
                if extra not in full_keys:
                    full_keys.append(extra)
                if extra not in index_keys:
                    index_keys.append(extra)
        if word in table or not full_keys:
            continue
        table[word] = (order, score, full_keys, index_keys)
        order += 1
    return table


def pin(buckets, pinned, is_full, word_pinyin):
    added = 0
    for word, (_, _, full_keys, index_keys) in pinned.items():
        keys = full_keys if is_full else index_keys
        pinyin = word_pinyin.get(word)
        for key in keys:
            entries = buckets.setdefault(key, [])
            if is_full:
                filtered = [entry for entry in entries if entry[0] != word]
                inserted = len(entries) - len(filtered)
                entries[:] = [(word, pinyin)] + filtered
                if not inserted:
                    added += 1
            else:
                filtered = [item for item in entries if item != word]
                inserted = len(entries) - len(filtered)
                entries[:] = [word] + filtered
                if not inserted:
                    added += 1
            if len(entries) > MAX_ENTRIES:
                del entries[MAX_ENTRIES:]
    return added


def check(buckets, pinned, is_full):
    missing = []
    for word, (_, _, full_keys, index_keys) in pinned.items():
        keys = full_keys if is_full else index_keys
        for key in keys:
            entries = buckets.get(key, [])
            if is_full:
                ok = any(entry[0] == word for entry in entries)
            else:
                ok = word in entries
            if not ok:
                missing.append((key, word))
    return missing


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--root", default=".")
    parser.add_argument("--curated", default=os.path.join("tools", "t9_curated.tsv"))
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()

    assets = os.path.join(args.root, ASSETS)
    full_path = os.path.join(assets, "t9-full.txt")
    index_path = os.path.join(assets, "t9-index.txt")
    curated_path = os.path.join(args.root, args.curated)

    pinned = curated_entries(curated_path)
    word_pinyin = {word: entry[2] for word, entry in pinned.items()}
    # Re-read the pinyin from the curated file (load_curated does not return it).
    word_pinyin = {}
    for word, syllables, _score, _extras in load_curated(curated_path):
        word_pinyin[word] = "'".join(syllables)

    full_header, full = read_pairs(full_path)
    index_header, index = read_words(index_path)

    if args.check:
        bad = check(full, pinned, True) + check(index, pinned, False)
        if bad:
            print(f"t9-curated-tables: {len(bad)} missing pins")
            for key, word in bad[:10]:
                print(f"  missing: {word} @ {key}")
            return 1
        print(f"t9-curated-tables: PASS ({len(pinned)} curated words pinned)")
        return 0

    full_added = pin(full, pinned, True, word_pinyin)
    index_added = pin(index, pinned, False, word_pinyin)
    write_pairs(full_path, full_header, full)
    write_words(index_path, index_header, index)
    print(
        f"t9-curated-tables: pinned {len(pinned)} curated words "
        f"(full +{full_added} keys, index +{index_added} keys)"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
