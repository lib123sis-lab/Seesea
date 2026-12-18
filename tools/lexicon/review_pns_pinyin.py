#!/usr/bin/env python3
"""Create provenance-linked, unshipped pronunciation review rows for Punishing: Gray Raven.

This script does NOT add words to the installed dictionary or assert game accuracy.
Names were extracted from published repository file paths, and all new proposed
readings must be checked against the game and reviewed by a human.
"""
import argparse
import csv
from pathlib import Path

from pypinyin import lazy_pinyin, Style

ROOT = Path(__file__).resolve().parents[2]
DATA = ROOT / "data/lexicon/games"
REVIEW = DATA / "review/pns-project-source-candidates.tsv"
EXISTING = DATA / "pns.txt"

def attested():
    known = {}
    for raw in EXISTING.read_text(encoding="utf-8").splitlines():
        if not raw.strip():
            continue
        name, spelling, weight = raw.rsplit(maxsplit=2)
        if weight != "0":
            raise ValueError("unexpected dictionary weight")
        known[name] = spelling
    return known

def rows():
    known = attested()
    with REVIEW.open(encoding="utf-8", newline="") as handle:
        sources = list(csv.DictReader(
            (line for line in handle if not line.startswith("#")), delimiter="\t"
        ))
    seen = set()
    for source in sources:
        key = (source["type"], source["name"])
        if not all(key) or key in seen or source["review_status"] != "needs_source_and_pinyin_review":
            raise ValueError("duplicate or unsupported source")
        seen.add(key)
        name = source["name"]
        if name in known:
            proposed, status = known[name], "previously_attested"
        else:
            plain = name.replace("·", "")
            segments = lazy_pinyin(plain, style=Style.NORMAL, strict=True, errors="default")
            proposed = "'".join(segments)
            status = "needs_manual_review"
            if not segments or any(not part.isascii() or not part.isalpha() for part in segments):
                status = "needs_spelling_or_symbol_review"
        yield (source["type"], name, proposed, status, source["source_path"])

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    result = list(rows())
    assert len(result) >= 100 and len(result) == len({(r[0], r[1]) for r in result})
    args.output.parent.mkdir(parents=True, exist_ok=True)
    with args.output.open("w", encoding="utf-8", newline="") as handle:
        writer = csv.writer(handle, delimiter="\t", lineterminator="\n")
        writer.writerow(["type", "name", "proposed_pinyin", "review_status", "source_path"])
        writer.writerows(result)
    print(f"{len(result)} review candidates, {sum(r[3] == 'previously_attested' for r in result)} have a previous manually-curated spelling; no new entries shipped")

if __name__ == "__main__":
    main()
