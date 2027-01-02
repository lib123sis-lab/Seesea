# SPDX-License-Identifier: LGPL-2.1-or-later
"""Audit WindowProbe output. An incomplete or rejected edit is never a fast sample."""
import argparse
from collections import Counter
import json
import math
from pathlib import Path
from statistics import median


def summarize(logs, minimum=100):
    modes = Counter()
    delays = []
    errors = []
    seen = set()
    for path in logs:
        if path.resolve() in seen:
            raise ValueError("duplicate run")
        seen.add(path.resolve())
        lines = path.read_text("utf-8-sig").splitlines()
        fields = dict(line.split(": ", 1)[1].split("=", 1)
                      for line in lines if line.startswith("INSTRUMENTATION_RESULT: ") and "=" in line)
        commits = json.loads(fields.get("commits", "[]"))
        timing = json.loads(fields.get("traversal", "[]"))
        samples = json.loads(fields.get("samples", "[]"))
        if ("INSTRUMENTATION_CODE: -1" not in lines or "error" in fields or not commits
                or len(commits) != len(timing) or len(commits) != len(samples)):
            errors.append([path.name, "incomplete"])
        for i, (commit, measurement, sample) in enumerate(zip(commits, timing, samples)):
            mode, case, expected, correct = commit
            delay = measurement["editorMs"]
            if (mode not in {"plain", "tail", "middle"} or not correct
                    or (measurement["mode"], measurement["case"]) != (mode, case)
                    or sample[:2] != [mode, case]
                    or not sample[4].startswith(f"text=[{expected}] composing=[]")
                    or not isinstance(delay, int) or delay < 0):
                errors.append([path.name, i, "wrong edit or missing timing"])
                continue
            modes[mode] += 1
            delays.append(delay)
    delays.sort()
    return dict(valid=len(delays), modes=dict(modes), failed=errors,
                complete=len(delays) >= minimum and len(modes) == 3 and not errors,
                median=median(delays) if delays else None,
                p95=delays[math.ceil(.95 * len(delays)) - 1] if delays else None,
                maximum=max(delays, default=None), over500=sum(d > 500 for d in delays))



def summarize_chords(logs, minimum=10000):
    """Check actual composing text independently, including a missing final result.

    The elapsed time is an accessibility observation, not a renderer timestamp.
    Keep this separate from editorMs and do not count partial runs as passes.
    """
    seed = "zigzszeizhezhuwoqunihaogzszi"
    gaps = (167, 100) + (67,) * 8
    groups = {ms: [] for ms in sorted(set(gaps))}
    errors = []
    seen = set()
    overlap = 0
    for path in logs:
        lines = path.read_text("utf-8-sig").splitlines()
        replies = [line.partition("samples=")[2] for line in lines
                   if line.startswith("INSTRUMENTATION_RESULT: samples=")]
        if (len(replies) != 1 or lines.count("INSTRUMENTATION_CODE: -1") != 1 or
                any(line.startswith("INSTRUMENTATION_RESULT: error=") for line in lines)):
            errors.append([path.name, "incomplete"])
            continue
        if replies[0] in seen:
            errors.append([path.name, "duplicate batch"])
            continue
        seen.add(replies[0])
        rows = json.loads(replies[0])
        if len(rows) != 30:
            errors.append([path.name, "batch length"])
            continue
        for index, row in enumerate(rows):
            seq, length, gap, chord, span, wait, correct, actual = row
            cut = (index % 5) * 2
            expected = seed[cut:] + seed[:cut]
            if (seq != index or gap != gaps[index % len(gaps)] or length != len(expected)
                    or chord is not (index % 3 != 2) or type(wait) is not int or wait < 0
                    or type(span) is not int or span < (length - 1) * gap):
                errors.append([path.name, index, "bad measurement"])
                continue
            if correct is not True or actual != expected:
                errors.append([path.name, index, "text mismatch"])
            groups[gap].append(wait)
            if chord:
                overlap += length

    keys = sum(map(len, groups.values())) * len(seed)
    speeds = {}
    for gap, samples in groups.items():
        samples.sort()
        speeds[round(1000 / gap)] = dict(
            keys=len(seed) * len(samples),
            p95=samples[math.ceil(.95 * len(samples)) - 1] if samples else None,
            maximum=max(samples, default=None),
        )
    complete = keys >= minimum and 0 < overlap < keys and all(groups.values()) and not errors
    return dict(keys=keys, overlap=overlap, failed=errors, complete=complete, by_rate=speeds,
                observed_within_target=complete and all(g["p95"] <= 200 for g in speeds.values()))


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("folder", type=Path)
    parser.add_argument("pattern")
    parser.add_argument("--chords", action="store_true")
    args = parser.parse_args()
    report = (summarize_chords if args.chords else summarize)(sorted(args.folder.glob(args.pattern)))
    print(json.dumps(report, ensure_ascii=False))
    raise SystemExit(0 if report.get("observed_within_target", report["complete"]) else 1)
