# SPDX-License-Identifier: LGPL-2.1-or-later
"""Prepare and score independent local paired dictation reviews.

Input JSONL rows: id, source, reference (1782 rendered text), candidate (rendered
text), family (speaker/utterance group). One representative per family. One
UTF-8 JSONL file per reviewer. Keep key.json private until voting is complete.
The reviewer fills vote with A/B/tie and marks facts and tone true or false
on each side. This is a V11 calculation only, never a release approval.
"""
import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path
from secrets import SystemRandom


def rows(path):
    records = {}
    with path.open(encoding="utf-8-sig") as stream:
        for line in stream:
            row = json.loads(line)
            key = row["id"]
            if not isinstance(key, str) or not key.strip() or key in records:
                raise ValueError("Invalid or duplicate item ID")
            records[key] = row
    if not records:
        raise ValueError("Empty evaluation")
    return records


def digest(row):
    values = [row[k] for k in ("id", "source", "A", "B")]
    return hashlib.sha256(json.dumps(values, ensure_ascii=False).encode()).hexdigest()


def prepare(path, out, reviewers=3):
    if reviewers < 3:
        raise ValueError("Three independent readers required")
    data = rows(path)
    if any(not isinstance(row[k], str) or not row[k].strip() for row in data.values()
           for k in ("family", "source", "candidate", "reference")):
        raise ValueError("Incomplete row")
    for column in ("family", "source"):
        if len({row[column].strip() for row in data.values()}) != len(data):
            raise ValueError("Repeated source or family")
    out.mkdir(exist_ok=False)
    rng = SystemRandom()
    keys = {}
    for reader in range(reviewers):
        name = f"reader-{reader + 1}.jsonl"
        keys[name] = {}
        ids = list(data)
        rng.shuffle(ids)
        with (out / name).open("x", encoding="utf-8") as stream:
            for item in ids:
                side = rng.choice("AB")
                row = data[item]
                task = dict(id=item, source=row["source"], vote="", factsA=None, factsB=None,
                            toneA=None, toneB=None)
                for label in "AB":
                    task[label] = row["candidate" if label == side else "reference"]
                keys[name][item] = [side, digest(task)]
                stream.write(json.dumps(task, ensure_ascii=False) + "\n")
    (out / "key.json").write_text(json.dumps(keys), encoding="utf-8")


def score(folder):
    keys = json.loads((folder / "key.json").read_text(encoding="utf-8"))
    if len(keys) < 3:
        raise ValueError("Incomplete panel")
    ids = set(next(iter(keys.values())))
    votes = Counter()
    facts, tone = set(), set()
    for name, mapping in keys.items():
        if Path(name).name != name:
            raise ValueError("Invalid reviewer path")
        forms = rows(folder / name)
        if set(forms) != ids or set(mapping) != ids:
            raise ValueError("Missing or additional reviews")
        for item, row in forms.items():
            side, fingerprint = mapping[item]
            if digest(row) != fingerprint or row["vote"] not in ("A", "B", "tie"):
                raise ValueError("Missing choice or changed wording")
            if any(type(row[k + label]) is not bool for label in "AB" for k in ("facts", "tone")):
                raise ValueError("Incomplete factual or tone assessment")
            if row["A"] == row["B"] and row["vote"] != "tie":
                raise ValueError("Identical alternatives must tie")
            if not row["facts" + side]:
                facts.add(item)
            if not row["tone" + side]:
                tone.add(item)
            if row["vote"] == side:
                votes[item] += 1
    wins = sum(2 * votes[item] > len(keys) for item in ids)
    return dict(total=len(ids), readers=len(keys), wins=wins, share=wins / len(ids),
                disputed_facts=sorted(facts), disputed_tone=sorted(tone),
                meets_vote_threshold=len(ids) >= 500 and 5 * wins >= 4 * len(ids))


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("folder", type=Path)
    cli.add_argument("--prepare", type=Path)
    cli.add_argument("--reviewers", type=int, default=3)
    args = cli.parse_args()
    if args.prepare:
        prepare(args.prepare, args.folder, args.reviewers)
    else:
        print(json.dumps(score(args.folder)))
