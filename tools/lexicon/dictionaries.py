#!/usr/bin/env python3
"""Rebuild only bundled supplemental dictionaries with libime's neutral score.

Never reads or rewrites a user's learned dictionary/history. The third field is
an additive decoder weight, not a raw frequency count. No corpus prior is claimed.
"""
import argparse
from collections import Counter, defaultdict
import hashlib
import json
import math
import os
from pathlib import Path
import subprocess


def records(text):
    rows = []
    for line in text.splitlines():
        if not line.strip():
            continue
        word, pinyin, score = line.rsplit(maxsplit=2)
        value = float(score)
        if not math.isfinite(value):
            raise ValueError("non-finite dictionary weight")
        rows.append((word, pinyin, value))
    return rows


def normalize(text):
    return "".join(f"{word} {pinyin} 0\n" for word, pinyin, _ in records(text))


def verify_roundtrip(expected, actual):
    if Counter(records(expected)) != Counter(records(actual)):
        raise ValueError("dictionary roundtrip changed words, spelling, multiplicity or weight")


def collisions(rows):
    groups = defaultdict(list)
    for word, pinyin in rows:
        key = "".join(s[0] for s in pinyin.split("'"))
        if len(key) >= 3:
            groups[key].append(word)
    return {key: words for key, words in groups.items() if len(words) > 1}


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--assets", type=Path, required=True)
    parser.add_argument("--converter", type=Path, required=True)
    parser.add_argument("--library-dir", type=Path)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    env = dict(os.environ)
    if args.library_dir:
        env["LD_LIBRARY_PATH"] = str(args.library_dir.resolve())
    converter = str(args.converter.resolve())
    manifest = {"version": "v043", "weight_policy": "neutral-0; native LM and user history retained", "dictionaries": {}}
    for name in ("personal-cn", "daily-cn"):
        source = args.assets / f"usr/share/fcitx5/pinyin/dictionaries/{name}.dict"
        before = args.output / f"{name}.before.txt"
        text = args.output / f"{name}.txt"
        binary = args.output / f"{name}.dict"
        after = args.output / f"{name}.roundtrip.txt"
        subprocess.run([converter, "-d", str(source), str(before)], env=env, check=True)
        text.write_text(normalize(before.read_text()), encoding="utf-8")
        subprocess.run([converter, str(text), str(binary)], env=env, check=True)
        subprocess.run([converter, "-d", str(binary), str(after)], env=env, check=True)
        verify_roundtrip(text.read_text(), after.read_text())
        manifest["dictionaries"][name] = {"entries": len(records(text.read_text())), "source_sha256": digest(source), "sha256": digest(binary), "score": 0}
    daily = args.assets / "dictionaries/daily-vocabulary.tsv"
    rows = [tuple(line.split("\t")[:2]) for line in daily.read_text().splitlines()[1:]]
    reports = Path(__file__).resolve().parents[2] / "app/build/reports/lexicon"
    reports.mkdir(parents=True, exist_ok=True)
    (reports / "abbreviation-conflicts.json").write_text(
        json.dumps(collisions(rows), ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )
    legacy = args.output / "legacy-v042-defaults.txt"
    legacy.write_bytes((args.assets / "dictionaries/daily-customphrase").read_bytes())
    (args.output / "defaults-v043.txt").write_text("kbky,1=可不可以\n", encoding="utf-8")
    manifest["legacy_defaults_sha256"] = digest(legacy)
    manifest["default_keys"] = ["kbky"]
    (args.output / "manifest-v043.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n")
    print(json.dumps(manifest, ensure_ascii=False))


if __name__ == "__main__":
    main()
