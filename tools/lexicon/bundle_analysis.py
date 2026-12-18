#!/usr/bin/env python3
"""Audit every downloadable lexicon pack that P2 turns into a bundled one.

Reads the shipped plain-text sources inside the release zips
(``source/*.txt`` or ``source/*.tsv``), applies the conservative quality gate
and reports duplicate/quality statistics so the bundling commit can quote
real numbers.

Accepted layouts::

    word reading score          # space separated
    word<TAB>reading<TAB>score  # tab separated, score optional
    pack<TAB>word<TAB>pinyin<TAB>...   # games tsv, header row skipped

Usage:
    python tools/lexicon/bundle_analysis.py --packs <dir-with-zips> --out <json>
"""

from __future__ import annotations

import argparse
import io
import json
import re
import zipfile
from collections import Counter
from pathlib import Path

READING = re.compile(r"^[a-z']+$")
CONTROL = re.compile(r"[\x00-\x1f\x7f]")


def split_columns(line: str) -> list[str] | None:
    text = line.rstrip("\r\n")
    if not text.strip():
        return None
    if "\t" in text:
        return text.split("\t")
    parts = text.rsplit(" ", 2)
    if len(parts) == 3 and not READING.match(parts[1]):
        # word may contain a space; fall back to the full split
        parts = text.split(" ")
    return parts


def parse(row: list[str], tsv_games: bool) -> tuple[tuple[str, str, float] | None, str | None]:
    if tsv_games:
        if len(row) < 4:
            return None, "short-tsv"
        word, reading, score_text = row[1], row[2], "0"
    else:
        if len(row) == 2:
            word, reading, score_text = row[0], row[1], "0"
        elif len(row) == 3:
            word, reading, score_text = row[0], row[1], row[2]
        else:
            return None, "not-three-columns"
    if not word:
        return None, "empty-word"
    if CONTROL.search(word):
        return None, "control-char"
    if " " in word or "\t" in word:
        return None, "space-in-word"
    if not READING.match(reading):
        return None, "bad-reading"
    try:
        score = float(score_text)
    except ValueError:
        return None, "bad-score"
    if score != score or score in (float("inf"), float("-inf")):
        return None, "non-finite-score"
    return (word, reading, score), None


def audit(zip_path: Path, shared: dict[tuple[str, str], float]):
    entries: dict[tuple[str, str], float] = {}
    rejected: Counter[str] = Counter()
    per_file: dict[str, int] = {}
    duplicates = 0
    cross_duplicates = 0
    tsv_games = "-games-" in zip_path.name
    with zipfile.ZipFile(zip_path) as archive:
        names = [
            n
            for n in archive.namelist()
            if n.startswith("source/")
            and n.endswith((".txt", ".tsv"))
            and not any(tag in n for tag in ("vocabulary", "unsupported", "conversion"))
        ]
        for name in sorted(names):
            count = 0
            with archive.open(name) as handle:
                stream = io.TextIOWrapper(handle, encoding="utf-8", errors="replace")
                header = None
                for line in stream:
                    if not line.strip():
                        continue
                    row = split_columns(line)
                    if row is None:
                        continue
                    if header is None and tsv_games:
                        header = row
                        continue
                    parsed, reason = parse(row, tsv_games)
                    count += 1
                    if parsed is None:
                        rejected[reason] += 1
                        continue
                    word, reading, score = parsed
                    key = (word, reading)
                    previous = entries.get(key)
                    if previous is not None:
                        duplicates += 1
                        if score > previous:
                            entries[key] = score
                    else:
                        entries[key] = score
                    if key in shared:
                        cross_duplicates += 1
                    else:
                        shared[key] = score
            per_file[name] = count
    lengths = Counter(min(len(word), 9) for word, _ in entries)
    return {
        "zip": zip_path.name,
        "files": per_file,
        "raw_entries": sum(per_file.values()),
        "unique_entries": len(entries),
        "duplicates_in_pack": duplicates,
        "duplicates_across_packs": cross_duplicates,
        "rejected": dict(sorted(rejected.items())),
        "length_histogram": {str(k): v for k, v in sorted(lengths.items())},
    }


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--packs", required=True)
    parser.add_argument("--out", required=True)
    args = parser.parse_args()

    shared: dict[tuple[str, str], float] = {}
    reports = [audit(path, shared) for path in sorted(Path(args.packs).glob("*.zip"))]
    summary = {
        "packs": reports,
        "total_raw": sum(r["raw_entries"] for r in reports),
        "total_unique": sum(r["unique_entries"] for r in reports),
        "universal_unique": len(shared),
        "duplicates_in_pack": sum(r["duplicates_in_pack"] for r in reports),
        "duplicates_across_packs": sum(r["duplicates_across_packs"] for r in reports),
        "rejected": dict(sorted(Counter({k: v for r in reports for k, v in r["rejected"].items()}).items())),
    }
    Path(args.out).write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps({k: summary[k] for k in ("total_raw", "total_unique", "universal_unique", "duplicates_in_pack", "duplicates_across_packs")}, ensure_ascii=False))
    for report in reports:
        print(report["zip"], report["raw_entries"], report["unique_entries"], report["duplicates_in_pack"], report["duplicates_across_packs"], report["rejected"])
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
