#!/usr/bin/env python3
"""Merge rime-ice base (existing modern-cn) with the maintained ext table.

Outputs a libime_pinyindict source file (word pinyin weight) plus a JSON report.
Existing weights are preserved; new proper nouns get the floor weight so they
never outrank commonly used words but become reachable at all.
"""
import argparse
import collections
import json
import re
from pathlib import Path

CJK = re.compile(r"^[\u4e00-\u9fff]+$")


def rime_rows(path):
    body = False
    for line in path.read_text(encoding="utf-8-sig").splitlines():
        if line.strip() == "...":
            body = True
            continue
        if not body or not line.strip() or line.lstrip().startswith("#"):
            continue
        yield line


def load_native(path):
    entries = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        if not line.strip():
            continue
        word, pinyin, weight = line.rsplit(maxsplit=2)
        entries[(word, pinyin)] = weight
    return entries


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--native", type=Path, required=True)
    ap.add_argument("--ext", type=Path, required=True)
    ap.add_argument("--out", type=Path, required=True)
    ap.add_argument("--floor", type=float, default=-9.75)
    args = ap.parse_args()

    native = load_native(args.native)
    words = {key[0] for key in native}
    floors = [float(v) for v in native.values()]
    floor = min(floors)

    added = []
    skipped_present = 0
    skipped_shape = 0
    skipped_dup = 0
    seen_new = set()
    for line in rime_rows(args.ext):
        fields = line.split("\t")
        if len(fields) < 2:
            continue
        word = fields[0].strip()
        pinyin = "'".join(fields[1].split())
        if not CJK.match(word) or not (2 <= len(word) <= 8):
            skipped_shape += 1
            continue
        if word in words:
            skipped_present += 1
            continue
        key = (word, pinyin)
        if key in seen_new:
            skipped_dup += 1
            continue
        seen_new.add(key)
        added.append((word, pinyin, floor))

    args.out.parent.mkdir(parents=True, exist_ok=True)
    with args.out.open("w", encoding="utf-8", newline="\n") as fh:
        for (word, pinyin), weight in native.items():
            fh.write(f"{word} {pinyin} {weight}\n")
        for word, pinyin, weight in added:
            fh.write(f"{word} {pinyin} {weight:.2f}\n")

    report = {
        "nativeEntries": len(native),
        "nativeUniqueWords": len(words),
        "addedEntries": len(added),
        "addedWithNewWord": len({w for w, _, _ in added}),
        "skippedWordAlreadyPresent": skipped_present,
        "skippedShapeFiltered": skipped_shape,
        "skippedDuplicate": skipped_dup,
        "floorWeight": floor,
        "totalEntries": len(native) + len(added),
    }
    report_path = args.out.with_suffix(".report.json")
    report_path.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(report, ensure_ascii=False))


if __name__ == "__main__":
    main()
