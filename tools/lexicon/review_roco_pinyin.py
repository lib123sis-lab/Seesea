#!/usr/bin/env python3
"""Produce reproducible phonetic *review suggestions* for sourced Roco names.

Output is NOT a shipping dictionary. Game names and polyphones must be reviewed,
and final binary/resource licensing must be checked before enabling any entry.
No runtime networking; inputs are pinned, reviewed files in the repository.
"""
import argparse
import csv
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
DATA = ROOT / "data/lexicon/games"
CANDIDATES = DATA / "review/roco-world-source-candidates.tsv"
# Use the dated review ledger. The live dictionary also includes unreviewed expansions.
EXISTING = DATA / "review/roco-primary-reviewed-20261023.tsv"


def existing_pinyin():
    result = {}
    with EXISTING.open(encoding="utf-8", newline="") as stream:
        for row in csv.DictReader(stream, delimiter="\t"):
            word = row["word"]
            if not row["review"] or not row["pinyin"] or word in result:
                raise ValueError(f"invalid review for {word}")
            result[word] = row["pinyin"]
    return result


def source_rows():
    with CANDIDATES.open(encoding="utf-8", newline="") as source:
        return list(csv.DictReader((line for line in source if not line.startswith("#")), delimiter="\t"))


def reviewed_decisions(path, rows):
    """Explicit auditable agent decisions, never inferred from automatic guesses."""
    if path is None:
        return {}
    by_name = {row["name"]: row for row in rows}
    result = {}
    with path.open(encoding="utf-8", newline="") as source:
        for decision in csv.DictReader((line for line in source if not line.startswith("#")), delimiter="\t"):
            name = decision.get("name", "")
            original = by_name.get(name)
            if not original or name in result or decision.get("source_pet_id") != original["source_pet_id"]:
                raise ValueError("unknown, duplicate or mismatched reviewed name: " + name)
            status = decision.get("review_status")
            if status not in {"agent_reading_reviewed", "needs_game_reading_review", "needs_symbol_review"}:
                raise ValueError("unsupported decision status: " + str(status))
            if not decision.get("evidence", "").startswith("https://") or not decision.get("notes", "").strip():
                raise ValueError("each decision needs source evidence and a review note: " + name)
            if status == "agent_reading_reviewed":
                spelling = decision.get("pinyin", "")
                if (not re.fullmatch(r"[a-z]+(?:'[a-z]+)*", spelling)
                        or len(spelling.split("'")) != len(name)
                        or not all("\u3400" <= char <= "\u9fff" for char in name)):
                    raise ValueError("reviewed spelling needs one normalized syllable per Han character: " + name)
            result[name] = decision
    return result


def suggestions(decisions=None, auto_pinyin=True):
    known = existing_pinyin()
    rows = source_rows()
    reviewed = reviewed_decisions(decisions, rows)
    if auto_pinyin:
        from pypinyin import lazy_pinyin, Style
    seen = set()
    for source in rows:
        name = source["name"]
        assert name and name not in seen and source["review_status"] == "needs_pinyin_review"
        seen.add(name)
        if name in reviewed:
            syllables = reviewed[name].get("pinyin", "")
            status = reviewed[name]["review_status"]
        elif name in known:
            syllables = known[name]
            status = "previously_attested"   # attested by the dated ledger
        elif not auto_pinyin:
            syllables = ""
            status = "needs_manual_review"
        else:
            # Source name is kept unchanged. The guessed spelling is never installed.
            # Punctuation/Latin numerals remain visible in the review-status field.
            cleaned = name.replace("·", "").replace("：", "").replace(":", "")
            parsed = lazy_pinyin(cleaned, style=Style.NORMAL, strict=True, errors="default")
            syllables = "'".join(parsed)
            status = "needs_manual_review"
            if any(not part.isascii() or not part.isalpha() for part in parsed):
                status = "needs_spelling_or_symbol_review"
        yield (source["source_pet_id"], source["catalog_number"], name, syllables, status)

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--decisions", type=Path, help="Explicit evidence-backed per-name review TSV; does not alter source candidates")
    parser.add_argument("--no-auto-pinyin", action="store_true", help="Leave unreviewed readings empty; works without pypinyin")
    args = parser.parse_args()
    prepared = list(suggestions(decisions=args.decisions, auto_pinyin=not args.no_auto_pinyin))
    assert len(prepared) >= 500 and len({x[2] for x in prepared}) == len(prepared)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    with args.output.open("w", encoding="utf-8", newline="") as target:
        writer = csv.writer(target, delimiter="\t", lineterminator="\n")
        writer.writerow(["source_pet_id", "catalog_number", "name", "proposed_pinyin", "review_status"])
        writer.writerows(prepared)
    statuses = {status: sum(record[4] == status for record in prepared) for status in set(record[4] for record in prepared)}
    print(f"{len(prepared)} candidate names, manually attested={statuses.get('previously_attested', 0)}; agent reading-reviewed={statuses.get('agent_reading_reviewed', 0)}; all output is staging, not shipping or official game audio attestation. {statuses}")

if __name__ == "__main__":
    main()
