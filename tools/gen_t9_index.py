#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Generate nine-key tables from the bundled dictionary sources.

Outputs:
  * t9-index.txt  initials digits -> top 8 words (abbreviation index)
  * t9-full.txt   full-pinyin digits -> top 10 words, value carries the pinyin
                  syllables after '|' so the keyboard can render partial runs
                  such as `5328539 -> 可不可以` with the `ke bu ke y` hint.

Encoding boundary (see also NineKeySegmenter/NineKeyFull KDoc):

  * index: key = digits of the *initials* of every syllable.  Used for
    shorthand lookups (`hh` -> 呵呵) and for exact full-run matches when the
    user's run happens to equal a word's initials.
  * full: key = digits of the *complete* pinyin of every syllable.
    Used for exact and prefix lookups (`43943` -> 和谐/河蟹/...).
  * abbrev: hand maintained `digits<TAB>word` table for long initials runs
    (`49559397` -> 关于莉莉周的一切) that no word table can expand.

Inputs are the dictionary resources used by the shipping build: the merged
work/t9-corpus6.txt word list (词 拼'音' 分数, produced by build_t9_corpus.py
from modern-cn/sogou/THUOCL/zhwiki, <=6 characters) plus the extra
official-hotwords.txt (词<TAB>拼'音'<TAB>0).  Scores are log10 probabilities: the closer to zero,
the more frequent (经济 -3.6 is commoner than 中国 -4.05, and -9.75 is the
tail).  A zero/absent score means "unknown" and ranks after every scored word;
otherwise the ~1.5M zhwiki zero rows outrank real words such as 河南/终于 and
push them out of both the 32-slot buckets and the 220k global cut.  The hot
word list is the exception: it is a curated priority list, so its zero scores
become HOTWORD_SCORE.  The pinned
acceptance words live in `tools/t9_curated.tsv` so the generator and manual
edits share one source of truth.
"""
import argparse
import hashlib
import json
import os
import re
import sys
from collections import defaultdict

DIGITS = {}
for letters, digit in (
    ("abc", "2"), ("def", "3"), ("ghi", "4"), ("jkl", "5"),
    ("mno", "6"), ("pqrs", "7"), ("tuv", "8"), ("wxyz", "9"),
):
    for ch in letters:
        DIGITS[ch] = digit

# Fallback only: the authoritative copy is tools/t9_curated.tsv.
CURATED_FALLBACK = {
    "沮丧": ("ju'sang", 1000.0),
    "蚌埠住了": ("beng'bu'zhu'le", 1000.0),
    "绷不住了": ("beng'bu'zhu'le", 1000.0),
    "可不可以": ("ke'bu'ke'yi", 1000.0),
    "克尔凯郭尔": ("ke'er'kai'guo'er", 1000.0),
    "寿喜锅": ("shou'xi'guo", 1000.0),
    "量大管饱": ("liang'da'guan'bao", 1000.0),
    "不接受": ("bu'jie'shou", 1000.0),
    "不理解": ("bu'li'jie", 1000.0),
    "呵呵": ("he'he", 1000.0),
    "好吧": ("hao'ba", 1000.0),
    "不要": ("bu'yao", 1000.0),
    "啊哈": ("a'ha", 1000.0),
    "和谐": ("he'xie", 1000.0),
    "河蟹": ("he'xie", 1000.0),
    "喝些": ("he'xie", 1000.0),
    "喝血": ("he'xie", 1000.0),
    "关于莉莉周的一切": ("guan'yu'li'li'zhou'de'yi'qie", 1000.0),
    "哭": ("ku", 1000.0),
    "毒": ("du", 1000.0),
}

HEADER_INDEX = "#t9-index v2"
HEADER_FULL = "#t9-full v1"
MAX_INDEX_PER_KEY = 32
SHORT_WORD_QUOTA = 12
MAX_FULL_PER_KEY = 32
FULL_WORDS = 220000
FULL_MAX_SYLLABLES = 10
FULL_MIN_SYLLABLES = 2
SYLLABLE_RE = re.compile(r"^[a-z]+$")
# Scores are log10 probabilities: higher (closer to zero) = more frequent.
# Rows whose source has no frequency (explicit 0 or a missing column) must not
# outrank them, so they get -inf and sort last.
UNKNOWN_SCORE = float("-inf")
# official-hotwords.txt is a curated priority list without frequencies; keep it
# ahead of every scored word (before zhwiki was added its 0s did that by accident).
HOTWORD_SCORE = float("inf")

# word -> (curated order, extra index keys pinned at the bucket head)
CURATED_META = {}


def parse_line(line):
    line = line.strip()
    if not line or line.startswith("#"):
        return None
    parts = line.split()
    if len(parts) < 2:
        return None
    word, pinyin = parts[0], parts[1].replace("u:", "v")
    syllables = [s for s in pinyin.split("'") if s]
    if not syllables or not all(SYLLABLE_RE.match(s) for s in syllables):
        return None
    try:
        # Missing scores (2-column files) are "unknown", not zero-frequency.
        score = float(parts[2]) if len(parts) > 2 else None
    except ValueError:
        return None
    return word, syllables, score


def digits_for(text):
    return "".join(DIGITS.get(ch, "") for ch in text)


def load_curated(path):
    """Read `word<TAB>pinyin<TAB>score`; missing file falls back to the legacy map."""
    if not path or not os.path.exists(path):
        print(f"warn: curated file missing ({path}), using built-in fallback", file=sys.stderr)
        return dict(CURATED_FALLBACK)
    curated = {}
    order = 0
    with open(path, "r", encoding="utf-8") as f:
        for lineno, raw in enumerate(f, 1):
            line = raw.strip()
            if not line or line.startswith("#"):
                continue
            parts = line.split("\t")
            if len(parts) < 2:
                print(f"{path}:{lineno}: expected word<TAB>pinyin[<TAB>score]", file=sys.stderr)
                continue
            word, pinyin = parts[0].strip(), parts[1].strip().replace("u:", "v")
            syllables = [s for s in pinyin.split("'") if s]
            if not word or not syllables or not all(SYLLABLE_RE.match(s) for s in syllables):
                print(f"{path}:{lineno}: invalid curated entry", file=sys.stderr)
                continue
            try:
                score = float(parts[2]) if len(parts) > 2 and parts[2].strip() else 1000.0
            except ValueError:
                score = 1000.0
            extra = []
            if len(parts) > 3 and parts[3].strip():
                extra = [k.strip() for k in parts[3].split(",") if k.strip().isdigit()]
            curated[word] = (pinyin, score)
            CURATED_META[word] = (order, extra)
            order += 1
    return curated


def read_source(path, words):
    if not path or not os.path.exists(path):
        print(f"skip missing source: {path}", file=sys.stderr)
        return
    # The hotword list is the only zero-score source that is a priority list
    # rather than pure coverage; zhwiki (and stray zero rows in modern/sogou)
    # carry no frequency and must rank last.
    hotword = "hotword" in os.path.basename(path).lower()
    with open(path, "r", encoding="utf-8", errors="ignore") as f:
        for line in f:
            parsed = parse_line(line)
            if not parsed:
                continue
            word, syllables, score = parsed
            if not word:
                continue
            if score is None or score >= 0:
                score = HOTWORD_SCORE if hotword else UNKNOWN_SCORE
            initials = digits_for("".join(s[0] for s in syllables))
            full = digits_for("".join(syllables))
            if not initials or not full:
                continue
            prev = words.get(word)
            candidate = (score, len(syllables), len(word), syllables, initials, full)
            # Higher score (closer to zero) wins; on a tie keep the candidate
            # with more syllables and characters.  Converting zero scores to
            # UNKNOWN/HOTWORD before merging means a real -4.05 row is never
            # replaced by a zhwiki 0 row for the same word.
            if (prev is None or candidate[0] > prev[0]
                    or (candidate[0] == prev[0] and candidate[1:3] > prev[1:3])):
                words[word] = candidate


def build_tables(words):
    """Return (index_table, full_table) for the collected words."""
    index = defaultdict(list)
    for word, (score, nsyl, nchar, syllables, initials, full) in words.items():
        # Single-syllable words are typed by their full pinyin digits (`du` = 38),
        # not by the bare initial (`d` = 3), so index them under `full`.
        base_keys = [full] if nsyl == 1 else [initials]
        meta = CURATED_META.get(word)
        keys = list(base_keys)
        if meta:
            keys.extend(k for k in meta[1] if k not in keys)
        order, _ = meta if meta else (None, [])
        prio = (0, order) if meta else (1, 0)
        for key in keys:
            index[key].append((prio, -score, nsyl, nchar, word))
    index_table = {}
    for key, rows in index.items():
        rows.sort()
        # Quota policy: long words sharing an index key must not crowd out the common
        # 2-3 character words users actually type (e.g. 淘宝 vs 淘宝系). Keep at least
        # SHORT_WORD_QUOTA slots for <=3-char entries, chosen by frequency rank, then
        # fill the rest in the original frequency order so curated pins stay first.
        chosen = set(range(min(len(rows), MAX_INDEX_PER_KEY)))
        short_positions = [i for i in chosen if rows[i][3] <= 3]
        if len(short_positions) < SHORT_WORD_QUOTA:
            reserved = set(short_positions)
            for i in range(MAX_INDEX_PER_KEY, len(rows)):
                if len(reserved) >= SHORT_WORD_QUOTA:
                    break
                if rows[i][3] <= 3:
                    reserved.add(i)
                    chosen.add(i)
            while len(chosen) > MAX_INDEX_PER_KEY:
                drop = max(i for i in chosen if rows[i][3] > 3)
                chosen.discard(drop)
        index_table[key] = [rows[i][4] for i in sorted(chosen)[:MAX_INDEX_PER_KEY]]

    # Global top words by frequency (descending score: -3.6 beats -4.05 beats -inf);
    # only 2..10 syllables enter the full table.
    ranked = [
        (score, nsyl, nchar, word, syllables, full)
        for word, (score, nsyl, nchar, syllables, initials, full) in words.items()
        if FULL_MIN_SYLLABLES <= nsyl <= FULL_MAX_SYLLABLES
    ]
    # Curated rows keep their file order on ties (explicit product expectations), so
    # rebuilding the corpus cannot shuffle pinned words such as 和谐/河蟹/喝些/喝血.
    ranked.sort(key=lambda r: (-r[0], r[1], r[2], CURATED_META.get(r[3], (1 << 30, []))[0], r[3]))
    # Curated words must survive the global cut: they are explicit product expectations
    # (e.g. 可不可以 under 5328539, 不好用 under 249) and are pinned ahead of the cutoff.
    curated_ranked = [r for r in ranked if r[3] in CURATED_META]
    curated_words = {r[3] for r in curated_ranked}
    ranked = curated_ranked + [r for r in ranked if r[3] not in curated_words]
    ranked = ranked[:FULL_WORDS]
    full = defaultdict(list)
    for score, nsyl, nchar, word, syllables, full_digits in ranked:
        bucket = full[full_digits]
        if len(bucket) >= MAX_FULL_PER_KEY:
            continue
        # A3: the key must be exactly the digit encoding of the syllables.
        if digits_for("".join(syllables)) != full_digits:
            raise AssertionError(f"full key mismatch for {word}: {full_digits}")
        entry = word + "|" + "'".join(syllables)
        if entry in bucket:  # A36: no duplicate word/pinyin rows in one bucket
            continue
        bucket.append(entry)
        # Curated extra keys double as full-table aliases: either a strict prefix of the
        # computed code (incomplete runs, e.g. 可不可以 under 5328539) or a legacy pin the
        # user actually typed (e.g. 阿德利 under 233354).
        meta = CURATED_META.get(word)
        if meta:
            for alias in meta[1]:
                if alias != full_digits and (len(alias) >= 6 or not full_digits.startswith(alias)):
                    alias_bucket = full[alias]
                    if len(alias_bucket) < 2 * MAX_FULL_PER_KEY and entry not in alias_bucket:
                        alias_bucket.append(entry)
    return index_table, {k: v for k, v in full.items()}


def render(header, table):
    lines = [header]
    for key in sorted(table):
        lines.append(key + "=" + "|".join(table[key]))
    return "\n".join(lines) + "\n"


def write_table(path, header, table):
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8", newline="\n") as f:
        f.write(render(header, table))
    os.replace(tmp, path)
    print(f"{path}: {len(table)} keys, {os.path.getsize(path)} bytes")


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def update_descriptor(descriptor_path, assets_root, files):
    desc = json.loads(open(descriptor_path, "r", encoding="utf-8").read())
    refreshed = {}
    for rel, _old in desc["files"].items():
        target = os.path.join(assets_root, rel.replace("/", os.sep))
        if os.path.isfile(target):
            refreshed[rel] = sha256_file(target)
    for path in files:
        rel = os.path.relpath(path, assets_root).replace(os.sep, "/")
        refreshed[rel] = sha256_file(path)
    desc["files"] = refreshed
    merged = dict(desc["files"])
    merged.update(desc.get("symlinks") or {})
    digest = hashlib.sha256(", ".join(k + v for k, v in sorted(merged.items())).encode()).hexdigest()
    desc["sha256"] = digest
    with open(descriptor_path, "w", encoding="utf-8", newline="\n") as f:
        json.dump(desc, f, ensure_ascii=False, indent=4)
        f.write("\n")
    print(f"{descriptor_path}: sha256={digest}")


def diff_report(actual, expected, label, limit=25):
    actual_lines = actual.splitlines()
    expected_lines = expected.splitlines()
    if actual_lines == expected_lines:
        return 0
    print(f"{label}: generated output differs from shipped asset", file=sys.stderr)
    a = dict(line.split("=", 1) for line in actual_lines if "=" in line)
    e = dict(line.split("=", 1) for line in expected_lines if "=" in line)
    only_asset = sorted(set(a) - set(e))
    only_gen = sorted(set(e) - set(a))
    changed = sorted(k for k in set(a) & set(e) if a[k] != e[k])
    for title, keys in (
        ("only in asset", only_asset[:limit]),
        ("only in generated", only_gen[:limit]),
        ("changed", changed[:limit]),
    ):
        if keys:
            print(f"  {title} ({len(keys)}): {', '.join(keys)}", file=sys.stderr)
    return max(len(only_asset), len(only_gen), len(changed))


def main():
    ap = argparse.ArgumentParser()
    workspace = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
    # Canonical word list for the index/full tables: build_t9_corpus.py merges
    # modern/sogou/thuocl/zhwiki into <=6-character words (the 7-10 character
    # tail stays in t9-all.t9a only).  Reading the raw sources here would add
    # ~245k long-key rows and grow t9-index.txt from 15 MB to 26 MB.
    ap.add_argument("--modern", nargs="+", default=[
        os.path.join(workspace, "work", "t9-corpus6.txt")])
    ap.add_argument("--sogou", nargs="+", default=[
        os.path.join(workspace, "lexicon-t7", "out", "sogou-v3", "source", "sogou-cn.txt"),
        os.path.join(workspace, "lexicon-t7", "out", "sogou-v3-ext", "sogou-extended.txt")])
    ap.add_argument("--hotwords", nargs="+", default=[os.path.join(workspace, "dictionary-private-source-20261023", "sogou-import-test", "official-hotwords.txt")])
    ap.add_argument("--curated", default=os.path.join(os.path.dirname(__file__), "t9_curated.tsv"))
    ap.add_argument("--out-index", default="")
    ap.add_argument("--out-full", default="")
    ap.add_argument("--check", action="store_true",
                    help="regenerate and compare with the shipped assets; exit 1 on drift")
    ap.add_argument("--dry-run", action="store_true",
                    help="with --check: print the would-be diff but exit 0 (A6)")
    ap.add_argument("--manifest", default="",
                    help="write an input/output hash manifest for --check-manifest")
    ap.add_argument("--check-manifest", action="store_true",
                    help="verify the recorded input/output hashes without regenerating")
    ap.add_argument("--update-descriptor", default="",
                    help="path to app/src/main/assets/descriptor.json to refresh after writing")
    args = ap.parse_args()

    if args.check_manifest:
        if not args.manifest or not os.path.exists(args.manifest):
            print("error: --check-manifest needs --manifest pointing at an existing file",
                  file=sys.stderr)
            return 2
        manifest = json.loads(open(args.manifest, encoding="utf-8").read())
        drift = []
        for path, digest in manifest.get("inputs", {}).items():
            if not os.path.exists(path) or sha256_file(path) != digest:
                drift.append(f"input changed: {path}")
        for path, digest in manifest.get("outputs", {}).items():
            if not os.path.exists(path) or sha256_file(path) != digest:
                drift.append(f"output changed: {path}")
        if drift:
            print("\n".join(drift), file=sys.stderr)
            return 1
        print(f"manifest ok ({len(manifest.get('outputs', {}))} outputs)")
        return 0

    if not args.out_index or not args.out_full:
        print("error: --modern/--out-index/--out-full are required", file=sys.stderr)
        return 2
    for src in args.modern + args.sogou + args.hotwords:
        if not os.path.exists(src):
            print(f"error: source missing: {src}", file=sys.stderr)
            return 2

    words = {}
    for src in args.modern:
        read_source(src, words)
    for src in args.sogou:
        read_source(src, words)
    for src in args.hotwords:
        read_source(src, words)
    curated = load_curated(args.curated)
    for word, (pinyin, score) in curated.items():
        syllables = [s for s in pinyin.split("'") if s]
        words[word] = (
            score, len(syllables), len(word), syllables,
            digits_for("".join(s[0] for s in syllables)),
            digits_for("".join(syllables)),
        )
    print(f"{len(words)} unique words", file=sys.stderr)

    index_table, full_table = build_tables(words)
    index_text = render(HEADER_INDEX, index_table)
    full_text = render(HEADER_FULL, full_table)

    if args.check:
        drift = 0
        for path, header, table in (
            (args.out_index, HEADER_INDEX, index_table),
            (args.out_full, HEADER_FULL, full_table),
        ):
            if not os.path.exists(path):
                print(f"error: asset missing: {path}", file=sys.stderr)
                drift += 1
                continue
            actual = open(path, encoding="utf-8").read()
            drift += diff_report(actual, render(header, table), path)
        if drift:
            if args.dry_run:
                print(f"DRY RUN: {drift} differing keys/rows (assets not written)", file=sys.stderr)
                return 0
            print(f"FAIL: {drift} differing keys/rows between generator and assets", file=sys.stderr)
            return 1
        print("OK: assets match the generator")
        return 0

    write_table(args.out_index, HEADER_INDEX, index_table)
    write_table(args.out_full, HEADER_FULL, full_table)

    if args.update_descriptor:
        assets_root = os.path.dirname(args.update_descriptor)  # descriptor.json lives in assets/
        update_descriptor(args.update_descriptor, assets_root, [args.out_index, args.out_full])

    if args.manifest:
        manifest = {
            "inputs": {p: sha256_file(p) for p in ([*args.modern, *args.sogou, *args.hotwords, args.curated] if isinstance(args.modern, list) else [args.modern, args.sogou, args.hotwords, args.curated])
                       if p and os.path.exists(p)},
            "outputs": {p: sha256_file(p) for p in (args.out_index, args.out_full)},
        }
        with open(args.manifest, "w", encoding="utf-8", newline="\n") as f:
            json.dump(manifest, f, ensure_ascii=False, indent=2)
            f.write("\n")
        print(f"{args.manifest}: manifest written")
    return 0


if __name__ == "__main__":
    sys.exit(main())
