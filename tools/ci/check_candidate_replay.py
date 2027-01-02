# SPDX-License-Identifier: LGPL-2.1-or-later
"""Check a disposable keyboard probe log. Distinguish stale text, empty rows and bad ranks."""
import argparse
import csv
import json
from pathlib import Path
import re
import statistics

# Strip only the complete accessibility label, including the mixed locale form on
# earlier APKs. The actual candidates and raw output in the report remain intact.
SPELL_LABEL = re.compile(
    r"^(?:拼写建议|拼寫建議|Spelling suggestion) (?:置信度|信心度|Confidence )(?:100|[0-9]{1,2})% "
)

def parse(log, expected=None, *, every=False):
    lines = [s.split("samples=", 1)[1] for s in log.splitlines()
             if s.startswith("INSTRUMENTATION_RESULT: samples=")]
    exits = [s.strip() for s in log.splitlines() if s.startswith("INSTRUMENTATION_CODE:")]
    if (len(lines) != 1 or exits != ["INSTRUMENTATION_CODE: -1"] or
            any(line.startswith("INSTRUMENTATION_RESULT: error=") for line in log.splitlines())):
        raise ValueError("probe ended without one complete result")
    cases = json.loads(lines[0])
    if not isinstance(cases, list) or not cases:
        raise ValueError("no cases")
    if every:
        # The multi-frame probe returns [code, frames]. Retain the original
        # two-read protocol for callers comparing only the settled result.
        for i, row in enumerate(cases):
            if not isinstance(row, list) or len(row) != 2 or not isinstance(row[1], list) or len(row[1]) < 2:
                raise ValueError("expected at least two observations per input")
            cases[i] = [row[0], *row[1]]
    for code, *frames in cases:
        if not every and len(frames) != 2:
            raise ValueError("expected exactly two observations")
        if not isinstance(code, str) or not re.fullmatch("[a-z]{1,48}", code):
            raise ValueError("invalid replay input")
        for ms, preedit, words in frames:
            if (type(ms) is not int or ms < 0 or not isinstance(preedit, str) or
                    not isinstance(words, list) or any(not isinstance(w, str) for w in words)):
                raise ValueError("invalid observation")
        if any(a[0] > b[0] for a, b in zip(frames, frames[1:])):
            raise ValueError("observation times reversed")
    if expected is not None and [row[0] for row in cases] != list(expected):
        raise ValueError("replay did not follow the requested sequence")
    return cases

def measure(cases, targets):
    for code, *frames in cases:
        target = targets.get(code, "")
        for stage, (ms, preedit, words) in enumerate(frames, 1):
            keys = re.sub("[ ']", "", preedit).lower()
            labels = [SPELL_LABEL.sub("", w) for w in words]
            rank = labels.index(target) + 1 if target and target in labels and keys == code else 0
            if keys != code:
                status = "preedit"
            elif not any(w.strip() for w in labels):
                status = "empty"
            elif all(w.lower() == code for w in labels):
                status = "placeholder"
            elif target and not rank:
                status = "missing"
            elif rank > 1:
                status = "lower"
            else:
                status = "first" if target else "unscored"
            yield code, target, stage, ms, preedit, rank, status, " / ".join(words)

def main():
    p = argparse.ArgumentParser()
    p.add_argument("targets", type=Path)
    p.add_argument("logs", nargs="+",type=Path)
    p.add_argument("--output", type=Path, required=True)
    p.add_argument("--sequence", help="Same underscore-separated cases passed to the probe")
    p.add_argument("--every", action="store_true",
                   help="Check all observations of a multi-frame probe, including blank and transient ones")
    args = p.parse_args()
    targets = dict(line.split(maxsplit=1) for line in args.targets.read_text("utf-8-sig").splitlines() if line.strip())
    expected = args.sequence.split("_") if args.sequence else None
    batches = [(file.stem, list(measure(parse(file.read_text("utf-8-sig"), expected, every=args.every), targets)))
               for file in args.logs]
    failed = False
    with args.output.open("w",encoding="utf-8-sig",newline="") as stream:
        writer = csv.writer(stream)
        writer.writerow(["组","输入","目标","采样次序","读取耗时毫秒","预编辑","目标位置","判定","候选"])
        for name, rows in batches:
            writer.writerows((name, *r) for r in rows)
            final = rows if args.every else rows[1::2]
            counts = {key:sum(r[6]==key for r in final) for key in sorted({r[6] for r in final})}
            print(name, len(final), counts, "median sample",statistics.median(r[3] for r in final))
            allowed = ("first",) if args.every else ("first", "unscored")
            failed |= any(r[6] not in allowed for r in final)
    return int(failed)

if __name__ == "__main__":
    raise SystemExit(main())
