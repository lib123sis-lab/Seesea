# SPDX-License-Identifier: LGPL-2.1-or-later
"""Build auditable 26-key fixtures. See replay.py for the observation format.

python tools/eval/reading_buckets.py cases.tsv --jieba PATH/TO/jieba-dict.txt [--tatoeba cmn.tsv.bz2]
Optional Tatoeba input uses pypinyin 0.56.0 and opencc-python-reimplemented 0.1.7.
Use the Mandarin sentence export from https://tatoeba.org/en/downloads locally.
Keep generated TSV outside the repository. Review source IDs, attribution and
license terms before any redistribution. Machine readings can be ambiguous.
python tools/eval/reading_buckets.py cases.tsv --observations results.jsonl
Use the same MIT dictionary as tools/gen_jieba_pos.py. Without it the bundled
40k POS subset is used. These are dictionary-based regression probes, not a
held-out accuracy estimate. Counts across categories must not be added as
distinct users, targets or queries. Only correction keys are synthetic.
"""
import argparse
import csv
import hashlib
import json
from pathlib import Path

from replay import ASSETS, HEAD, PIN, T9, fields, score

GOALS = dict(full=10000, initial=5000, mixed=5000, sentence=5000, idiom=5000,
             correction=5000, spoken=3000, proper=3000)
JIEBA_SHA = "7197c3211ddd98962b036cdf40324d1ea2bfaa12bd028e68faa70111a88e12a8"


def tags(path):
    if not path:
        return {word: pos for word, pos, _ in fields(ASSETS / "ranking/jieba-pos.tsv")}
    if hashlib.sha256(path.read_bytes()).hexdigest() != JIEBA_SHA:
        raise ValueError("Unexpected Jieba version. Expected SHA-256 " + JIEBA_SHA)
    result = {}
    for row in path.read_text(encoding="utf8").splitlines():
        word, _, pos = row.split()
        result[word] = pos
    return result


def build(path):
    pos = tags(path)
    valid = dict(fields(ASSETS / "pinyin/syllable-chars.tsv"))
    cases = {key: {} for key in GOALS}

    def add(group, word, code, source, mode="full"):
        rows = cases[group]
        if len(rows) < GOALS[group]:
            rows.setdefault(word, (group, "26", mode, code, word, source))

    def accept(word, parts, source, spoken=False):
        if not (2 <= len(word) == len(parts) and all(
                c in valid.get(p, "") for c, p in zip(word, parts))):
            return
        full = "".join(parts)
        if len(full) > 40:
            return
        if spoken:
            add("spoken", word, full, source)
            if len(word) >= 8:
                add("sentence", word, full, source)
        label = pos.get(word)
        if label == "i":
            add("idiom", word, full, source + "+jieba:i")
        if label in {"nr", "nrfg", "nrt", "ns", "nt", "nz"}:
            add("proper", word, full, source + "+jieba:" + label)
        add("full", word, full, source)
        initials = "".join(p[0] for p in parts)
        if initials != full:
            add("initial", word, initials, source, "initial")
        mixed = "".join(p if i % 2 == 0 else p[0] for i, p in enumerate(parts))
        if mixed not in (full, initials):
            add("mixed", word, mixed, source, "mixed")
        if 5 <= len(full) < 40:
            i = len(full) // 2
            if len(cases["correction"]) % 2 and full[i] != full[i - 1]:
                error = full[:i-1] + full[i] + full[i-1] + full[i+1:]
                mode = "transpose"
            else:
                error = full[:i] + full[i-1:]
                mode = "repeat"
            add("correction", word, error, source + "+synthetic-edit", mode)

    for word, raw, category, sources, _ in fields(ASSETS / "lexicon/readings.tsv"):
        if sources == "music-vocabulary":
            continue
        spoken = set(category.split(",")) & {"日常交流", "日常交流补充", "日常短句"}
        accept(word, raw.split("'"), sources + ":" + category, spoken)
    for row, in fields(PIN / "t9-full.txt"):
        digits, values = row.split("=", 1)
        pairs = values.split("|")
        if len(pairs) % 2:
            raise ValueError("Unpaired reading in " + digits)
        for word, raw in zip(pairs[::2], pairs[1::2]):
            if word in pos and raw.replace("'", "").translate(T9) == digits:
                accept(word, raw.split("'"), "t9-full")
    authored = ASSETS.parents[3] / "data/correction/sentence-regression-20261024.json"
    for entry in json.loads(authored.read_text(encoding="utf8"))["cases"]:
        if entry["kind"] == "authored-correct" and len(entry["expected"]) >= 8:
            full = entry["queries"][0].replace("'", "")
            if len(full) <= 40:
                add("sentence", entry["expected"], full, "sentence-regression:authored")
    for rows in cases.values():
        yield from rows.values()


def append_tatoeba(cases, archive):
    """Optional local Tatoeba cmn.tsv.bz2. No downloading or redistribution.

    Strip terminal punctuation, skip internal punctuation, numbers, Latin text
    and non-simplified forms. Keep original sentence IDs for source review.
    Mandarin sentence-final particles or direct conversational questions are
    written dialogue proxies, never recorded speech or real typing logs.
    """
    import bz2
    import re
    import pypinyin
    import opencc

    print("Tatoeba SHA-256", hashlib.sha256(archive.read_bytes()).hexdigest())
    simplified = opencc.OpenCC("t2s")
    targets = {name: {r[4] for r in cases if r[0] == name} for name in ("spoken", "sentence")}
    seen = set.union(*targets.values())
    with bz2.open(archive, "rt", encoding="utf-8-sig") as stream:
        for line in stream:
            sid, language, text = line.rstrip("\r\n").split("\t", 2)
            if language != "cmn" or not sid.isdecimal():
                continue
            word = text.rstrip("。！？?!…")
            if word in seen or not re.fullmatch("[一-鿿]{3,16}", word):
                continue
            if len(word) <= 7 or (len(word) <= 9 and word.endswith(("吗", "呢", "吧"))):
                if not (word.endswith(tuple("吗呢吧呀啊啦嘛哦哟呗喽诶"))
                        or word.startswith(("请问", "请你", "请您", "请给", "请帮", "帮我", "咱们", "别怕", "谢谢你", "对不起"))
                        or (text.endswith(("?", "？")) and word.startswith(("你", "您", "我们", "咱们"))
                            and any(q in word for q in ("什么", "怎么", "哪", "谁", "不", "几", "多少")))):
                    continue
                group = "spoken"
                label = "written-dialogue-proxy"
            else:
                group = "sentence"
                label = "written-long"
            if len(targets[group]) >= GOALS[group] or simplified.convert(word) != word:
                continue
            parts = pypinyin.lazy_pinyin(word, style=pypinyin.Style.NORMAL, strict=True)
            code = "".join(parts)
            if len(parts) != len(word) or not re.fullmatch("[a-z]{3,40}", code):
                continue
            source = f"Tatoeba:cmn:{sid}:{label}:machine-pypinyin-{pypinyin.__version__}:" + "'".join(parts)
            cases.append((group, "26", "full", code, word, source))
            targets[group].add(word)
            seen.add(word)
            if all(len(rows) >= GOALS[name] for name, rows in targets.items()):
                break


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("cases", type=Path)
    parser.add_argument("--jieba", type=Path)
    parser.add_argument("--tatoeba", type=Path, help="local cmn.tsv.bz2 for external evaluation only")
    parser.add_argument("--observations", type=Path)
    args = parser.parse_args()
    if args.observations:
        rows = fields(args.cases)
        if tuple(next(rows)) != HEAD:
            raise ValueError("Bad TSV header")
        cases = list(rows)
        with args.observations.open(encoding="utf8") as stream:
            observations = [json.loads(line) for line in stream]
    else:
        cases = list(build(args.jieba))
        if args.tatoeba:
            append_tatoeba(cases, args.tatoeba)
        with args.cases.open("x", encoding="utf8", newline="") as out:
            writer = csv.writer(out, delimiter="\t", lineterminator="\n")
            writer.writerow(HEAD)
            writer.writerows(cases)
        observations = []
    print("sha256", hashlib.sha256(args.cases.read_bytes()).hexdigest())
    for name, goal in GOALS.items():
        rows = [r for r in cases if r[0] == name]
        print(name, len(rows), "/", goal, "unique codes", len({r[3] for r in rows}))
        if args.observations:
            for mode, result in score(rows, observations).items():
                print(mode, dict(result))


if __name__ == "__main__":
    main()
