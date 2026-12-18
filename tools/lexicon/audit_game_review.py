#!/usr/bin/env python3
"""Audit provenance and review backlog without promoting unreviewed game names.

No downloads, model inference, generated readings or runtime dictionary writes.
This audit concerns *source* records, not Android/libime installation quality.
"""
import argparse
import csv
import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
PACKS = {"roco-world": "roco-world-source-candidates.tsv", "pns": "pns-project-source-candidates.tsv"}
HEADERS = {
    "roco-world": ("source_pet_id", "catalog_number", "name", "review_status"),
    "pns": ("type", "name", "source_path", "review_status"),
}


def read_tsv(path, fields):
    with path.open(encoding="utf-8-sig", newline="") as source:
        reader = csv.DictReader((line for line in source if not line.startswith("#")), delimiter="\t")
        if tuple(reader.fieldnames or ()) != tuple(fields):
            raise ValueError(f"{path}: expected header {fields!r}")
        rows = list(reader)
    for i, row in enumerate(rows, 2):
        if None in row or any(row[key] is None or not row[key].strip() for key in fields):
            raise ValueError(f"{path}: malformed/empty record at row {i}")
    return rows


def audit(root):
    data = root / "data/lexicon/games"
    sources = json.loads((data / "sources.json").read_text(encoding="utf-8"))["sources"]
    installed = read_tsv(data / "entries.tsv", ("pack", "word", "pinyin", "category", "source"))
    approved = {pack: set() for pack in PACKS}
    for row in installed:
        pack, name = row["pack"], row["word"]
        if pack not in PACKS or name in approved[pack] or row["source"] not in sources:
            raise ValueError(f"Invalid installed entry/source: {pack}: {name}")
        if not re.fullmatch(r"[a-z]+(?:'[a-z]+)*", row["pinyin"]):
            raise ValueError(f"Unverified pinyin format: {pack}: {name}")
        approved[pack].add(name)
    results = {}
    review_queue = []
    for pack, filename in PACKS.items():
        rows = read_tsv(data / "review" / filename, HEADERS[pack])
        seen = set()
        covered = set()
        for row in rows:
            name = row["name"]
            identity = name if pack == "roco-world" else (row["type"], name)
            if identity in seen:
                raise ValueError(f"Repeated source record: {pack}: {identity}")
            seen.add(identity)
            if (pack == "roco-world" and row["review_status"] != "needs_pinyin_review") or (pack == "pns" and row["review_status"] != "needs_source_and_pinyin_review"):
                raise ValueError(f"Unexpected candidate status: {pack}: {name}")
            if name in approved[pack]:
                covered.add(name)
                continue
            review_queue.append({"pack": pack, "name": name,
                                 "source_ref": row["source_pet_id"] if pack == "roco-world" else row["source_path"],
                                 "status": row["review_status"]})
        results[pack] = {
            "installed_attested": len(approved[pack]),
            "source_records_pending_review": len(rows),
            "source_names_already_installed": len(covered),
            "not_yet_installed_source_records": sum(item["pack"] == pack for item in review_queue),
            "missing_to_500": max(0, 500 - len(approved[pack])),
            "review_complete": False,
            "safe_to_publish_new_entries": False,
        }
    return {"scope": "review backlog only; no source record automatically approved", "packs": results}, review_queue


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=ROOT)
    parser.add_argument("--report", type=Path, help="Optional JSON report output")
    parser.add_argument("--queue", type=Path, help="Optional TSV manual review queue; NOT a dictionary")
    args = parser.parse_args()
    report, queue = audit(args.root)
    if args.report:
        args.report.parent.mkdir(parents=True, exist_ok=True)
        args.report.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    if args.queue:
        args.queue.parent.mkdir(parents=True, exist_ok=True)
        with args.queue.open("w", encoding="utf-8", newline="") as output:
            writer = csv.DictWriter(output, fieldnames=("pack", "name", "source_ref", "status"), delimiter="\t", lineterminator="\n")
            writer.writeheader()
            writer.writerows(queue)
    print(json.dumps(report, ensure_ascii=False, sort_keys=True))


if __name__ == "__main__":
    main()
