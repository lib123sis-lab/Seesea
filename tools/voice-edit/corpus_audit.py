"""Audit local dictation JSONL without exporting any source text.

Train and evaluation files use category, source, scope, teacher, cleaning,
family, raw, target, speaker, recording. For unrecorded material, speaker and
recording must both be null. Optional review includes reviewer, usable,
facts_ok. Family is the shared template group assigned before splitting.
"""
import argparse
from collections import Counter
import hashlib
import json
import re
import sqlite3
import unicodedata
from pathlib import Path
from tempfile import TemporaryDirectory

MINIMUM = dict(daily=100000, filler=50000, repair=80000, punctuation=80000,
               logic=60000, mail=40000, academic=30000, list=30000,
               facts=50000, unchanged=80000)


def fingerprint(value):
    return hashlib.sha256(value.encode("utf-8")).digest()


def normalize(text):
    return re.sub(r"[\W_]+", "", unicodedata.normalize("NFKC", text).casefold())


def audit(train, evaluation):
    counts, problems, samples, usable = (Counter() for _ in range(4))
    sources = {}
    with TemporaryDirectory(dir=train.parent) as workspace:
        db = sqlite3.connect(Path(workspace) / "audit.db")
        try:
            db.execute("CREATE TABLE seen(kind, digest, split, PRIMARY KEY(kind,digest)) WITHOUT ROWID")
            for split, path in (("eval", evaluation), ("train", train)):
                checksum = hashlib.sha256()
                with path.open("rb") as stream:
                    for index, line in enumerate(stream, 1):
                        checksum.update(line)
                        row = json.loads(line)
                        if not all(isinstance(row.get(k), str) and row[k].strip() for k in
                                   ("source", "scope", "teacher", "cleaning", "family", "raw", "target")):
                            raise ValueError(f"{split} line {index} missing provenance or text")
                        category = row["category"]
                        if category not in MINIMUM:
                            raise ValueError(f"{split} line {index} invalid category")
                        if split == "train" and row["scope"] != "training":
                            problems["scope"] += 1
                        if (row["speaker"] is None) != (row["recording"] is None):
                            problems["recording_metadata"] += 1
                        raw = normalize(row["raw"])
                        if not raw or not normalize(row["target"]):
                            problems["empty"] += 1
                        if category == "unchanged" and row["raw"] != row["target"]:
                            problems["changed_control"] += 1
                        keys = dict(raw=raw, family=row["family"], skeleton=re.sub(r"\d+", "#", raw))
                        for k in ("speaker", "recording"):
                            if row[k] is not None:
                                if not isinstance(row[k], str) or not row[k].strip():
                                    raise ValueError(f"{split} line {index} invalid {k}")
                                keys[k] = row[k]
                        duplicate = False
                        for kind, value in keys.items():
                            key = (kind, fingerprint(value.strip()))
                            if db.execute("INSERT OR IGNORE INTO seen VALUES(?,?,?)", (*key, split)).rowcount:
                                continue
                            if db.execute("SELECT split FROM seen WHERE kind=? AND digest=?", key).fetchone()[0] != split:
                                problems["overlap_" + kind] += 1
                            if kind == "raw":
                                duplicate = True
                                problems["duplicate_" + split] += 1
                        if split != "train" or duplicate:
                            continue
                        counts[category] += 1
                        check = row.get("review")
                        if check is not None:
                            if not isinstance(check.get("reviewer"), str) or not check["reviewer"].strip() or any(
                                    type(check.get(k)) is not bool for k in ("usable", "facts_ok")):
                                raise ValueError(f"invalid review at line {index}")
                            samples[category] += 1
                            usable[category] += int(check["usable"])
                            if not check["facts_ok"]:
                                problems["fact_error"] += 1
                if checksum.digest() == hashlib.sha256().digest():
                    problems["empty_" + split] += 1
                sources[split] = checksum.hexdigest()
        finally:
            db.close()
    for key, minimum in MINIMUM.items():
        if counts[key] < minimum:
            problems["missing_" + key] = minimum - counts[key]
        if samples[key] < 200 or 100 * usable[key] < 98 * samples[key]:
            problems["review_" + key] += 1
    return dict(sha256=sources, unique=counts, reviewed=samples, usable=usable,
                violations=problems, checks_passed=not problems)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("train", type=Path)
    parser.add_argument("evaluation", type=Path)
    args = parser.parse_args()
    result = audit(args.train, args.evaluation)
    print(json.dumps(result, ensure_ascii=False, indent=2))
    raise SystemExit(0 if result["checks_passed"] else 1)
