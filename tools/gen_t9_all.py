#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Generate the whole-dictionary nine-key fallback table (`t9-all.txt`).

The table maps a *full-pinyin* digit key to at most `--max-per-key` words,
ranked by dictionary frequency (log10 probability: higher = more common):

    digits=word|word|...

Sources (all `word pinyin score`, whitespace separated):

  * modern-cn.txt   bundled core dictionary (negative log frequency, higher is
                    more common, kept as-is so the bucket order is real);
  * sogou source/*.txt   cell-dictionary exports (third column is a weight,
                    usually 0 or the -10 floor; those entries get a neutral
                    score so they can fill a key but do not displace core
                    words);
  * tools/t9_curated.tsv  pinned acceptance words, injected with score 1000 so
                    an over-full key can never drop them.  An optional third
                    TSV column pins a custom score (used to order words that
                    share a key, e.g. 牛逼 above 牛比).

The generator is deterministic (sorted keys, `(-score, word)` order) and can be
re-run; it also emits the per-word ordinal weights consumed by
`tools/pack_t9_all.mjs --weights`.

Usage:
  python tools/gen_t9_all.py                       # write work/t9-all.txt + weights (not shipped)
  python tools/gen_t9_all.py --max-per-key 12 --max-word-len 6
  python tools/gen_t9_all.py --check               # exit 1 if the asset is stale
"""
import argparse
import hashlib
import json
import os
import re
import sys
from collections import Counter, defaultdict

DIGITS = {}
for _letters, _digit in (
    ("abc", "2"), ("def", "3"), ("ghi", "4"), ("jkl", "5"),
    ("mno", "6"), ("pqrs", "7"), ("tuv", "8"), ("wxyz", "9"),
):
    for _ch in _letters:
        DIGITS[_ch] = _digit

SYLLABLE_RE = re.compile(r"^[a-z]+$")
DIGITS_RE = re.compile(r"^[2-9]+$")

# Values used by the frozen binary format (see docs/development-v058/t9-all-binary-format.md).
WEIGHT_TOP = 65535
WEIGHT_STEP = 4096  # rank 0 -> 65535, rank 11 -> 20480

MAX_KEY_DIGITS = 64  # guard against absurd readings
# Source files use this score as a "no frequency" floor (sogou exports write -10
# on every row).  Anything at or below it is treated as neutral, like a 0 weight.
FLOOR_SCORE = -9.9

SINGLE_CHAR_NOTE = "single-character curated words live in ninekey/t9-chars.tsv"


def is_han(text):
    return all("\u4e00" <= ch <= "\u9fff" for ch in text)


def key_for(syllables):
    out = []
    for syllable in syllables:
        for ch in syllable:
            digit = DIGITS.get(ch)
            if digit is None:
                return None
            out.append(digit)
    key = "".join(out)
    if not DIGITS_RE.match(key) or len(key) > MAX_KEY_DIGITS:
        return None
    return key


def parse_source(path, neutral_score, min_len, max_len):
    """Yield (word, key, score, syllables) for valid entries in one source file."""
    try:
        handle = open(path, "r", encoding="utf-8-sig")
    except FileNotFoundError:
        print(f"warn: source missing: {path}", file=sys.stderr)
        return
    with handle:
        for raw in handle:
            parts = raw.split()
            if len(parts) < 2 or raw.lstrip().startswith("#"):
                continue
            word = parts[0]
            if not (min_len <= len(word) <= max_len):
                continue
            syllables = [s for s in parts[1].replace("u:", "v").split("'") if s]
            if not is_han(word) or not syllables:
                continue
            if not all(SYLLABLE_RE.match(s) for s in syllables):
                continue
            key = key_for(syllables)
            if key is None:
                continue
            try:
                score = float(parts[2]) if len(parts) > 2 else neutral_score
            except ValueError:
                score = neutral_score
            # Scores are log10 probabilities: negative values are real, and the
            # closer to zero the more common the word.  Collapsing every negative
            # score to `neutral_score` threw that ranking away and left each key
            # in code-point order (微信 sat behind 唯心/威信 and 终于 behind a
            # dozen 中军-ish words).  Keep real scores; treat only "no frequency"
            # markers as neutral: zero/positive third columns (sogou weights and
            # frequency-less lists) and the -10 floor used by sogou exports.
            if score >= 0 or score <= FLOOR_SCORE:
                score = neutral_score
            yield word, key, score, syllables


def load_curated(path):
    entries = []
    if not path or not os.path.exists(path):
        print(f"warn: curated file missing: {path}", file=sys.stderr)
        return entries
    with open(path, "r", encoding="utf-8") as handle:
        for lineno, raw in enumerate(handle, 1):
            line = raw.strip()
            if not line or line.startswith("#"):
                continue
            parts = line.split("\t")
            if len(parts) < 2:
                print(f"{path}:{lineno}: expected word<TAB>pinyin[<TAB>score]", file=sys.stderr)
                continue
            word = parts[0].strip()
            syllables = [s for s in parts[1].strip().replace("u:", "v").split("'") if s]
            if not word or not syllables or not all(SYLLABLE_RE.match(s) for s in syllables):
                print(f"{path}:{lineno}: invalid curated entry", file=sys.stderr)
                continue
            score = 1000.0
            if len(parts) >= 3 and parts[2].strip():
                try:
                    score = float(parts[2])
                except ValueError:
                    print(f"{path}:{lineno}: invalid curated score", file=sys.stderr)
                    continue
            # Optional 4th column: extra digit keys the curated word must also
            # answer for (legacy pins / real-world mistypings, e.g. the doubled
            # `n` in `gaoxinngjian` -> 426946645426 for 高行健).
            extras = []
            if len(parts) >= 4 and parts[3].strip():
                extras = [k.strip() for k in parts[3].split(",")
                          if k.strip().isdigit() and 2 <= len(k.strip()) <= MAX_KEY_DIGITS]
            entries.append((word, syllables, score, extras))
    return entries


def build(args):
    words = defaultdict(dict)  # key -> word -> best score
    source_counts = Counter()

    def add(word, key, score):
        current = words[key].get(word)
        if current is None or score > current:
            words[key][word] = score

    for path in args.modern:
        for word, key, score, _ in parse_source(path, -6.0, args.min_word_len, args.max_word_len):
            add(word, key, score)
            source_counts[os.path.basename(path)] += 1
    for path in args.sogou:
        for word, key, score, _ in parse_source(path, -4.5, args.min_word_len, args.max_word_len):
            add(word, key, score)
            source_counts[os.path.basename(path)] += 1
    for path in args.extra:
        for word, key, score, _ in parse_source(path, -5.0, args.min_word_len, args.max_word_len):
            add(word, key, score)
            source_counts[os.path.basename(path)] += 1

    curated = load_curated(args.curated)
    injected = 0
    single_char = 0
    for word, syllables, score, extras in curated:
        if len(word) < args.min_word_len:
            single_char += 1
            continue
        if len(word) > args.max_word_len:
            continue
        key = key_for(syllables)
        if key is None:
            continue
        add(word, key, score)
        injected += 1
        for alias in extras:
            if alias != key:
                add(word, alias, score)

    lines = []
    weights = []
    kept_words = 0
    len_dist = Counter()
    per_key_dist = Counter()
    dropped_by_cap = 0
    # Bytewise order (not length-first): t9-all.idx groups keys by their first
    # two digits and expects every such prefix to be one contiguous range, which
    # only holds when keys are sorted lexicographically.
    for key in sorted(words):
        ranked = sorted(words[key].items(), key=lambda item: (-item[1], item[0]))
        if len(ranked) > args.max_per_key:
            dropped_by_cap += len(ranked) - args.max_per_key
            ranked = ranked[: args.max_per_key]
        line_words = [word for word, _ in ranked]
        lines.append(key + "=" + "|".join(line_words))
        kept_words += len(line_words)
        per_key_dist[len(line_words)] += 1
        for rank, word in enumerate(line_words):
            len_dist[len(word)] += 1
            weights.append((key, word, max(0, WEIGHT_TOP - rank * WEIGHT_STEP)))

    text = "\n".join(lines) + "\n"
    return {
        "text": text,
        "weights": weights,
        "keys": len(lines),
        "words": kept_words,
        "source_counts": dict(source_counts),
        "curated": {"total": len(curated), "injected": injected, "single_char_skipped": single_char},
        "dropped_by_cap": dropped_by_cap,
        "len_dist": dict(sorted(len_dist.items())),
        "per_key_dist": dict(sorted(per_key_dist.items())),
    }


def long_samples(model, limit=5):
    """Pick first 5 words of length 5-6 in key order, with their digit keys."""
    samples = []
    for line in model["text"].splitlines():
        key, value = line.split("=", 1)
        for word in value.split("|"):
            if 5 <= len(word) <= 6 and len(set(word)) >= 3:
                samples.append({"word": word, "key": key, "chars": len(word)})
                break
        if len(samples) >= limit:
            break
    return samples


def sha256_text(text):
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def main(argv):
    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    workspace = os.path.dirname(root)
    default_assets = os.path.join(root, "app", "src", "main", "assets")
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--modern", nargs="+",
                        default=[
                            os.path.join(workspace, "dictionary-resources-20261023", "modern-cn.txt"),
                            os.path.join(workspace, "lexicon-t7", "analysis", "dedupe", "rime.kept.txt"),
                            os.path.join(workspace, "lexicon-t7", "analysis", "dedupe", "zhwiki.kept.txt"),
                            os.path.join(workspace, "lexicon-t7", "modern-cn-v3.txt"),
                        ])
    parser.add_argument("--sogou", nargs="+", default=[
        os.path.join(workspace, "lexicon-t7", "out", "sogou-v3", "source", "sogou-cn.txt"),
        os.path.join(workspace, "lexicon-t7", "out", "sogou-v3-ext", "sogou-extended.txt"),
        os.path.join(workspace, "dictionary-resources-20261024", "sogou-v2", "package", "source", "sogou-idioms.txt"),
        os.path.join(workspace, "dictionary-resources-20261024", "sogou-v2", "package", "source", "sogou-places.txt"),
        os.path.join(workspace, "dictionary-private-source-20261023", "sogou-import-test", "official-hotwords.txt")
    ])
    parser.add_argument("--extra", nargs="+", default=[])
    parser.add_argument("--curated", default=os.path.join(root, "tools", "t9_curated.tsv"))
    parser.add_argument("--out", default=os.path.join(root, "work", "t9-all.txt"))
    parser.add_argument("--weights", default=os.path.join(root, "work", "t9-all.weights.tsv"))
    parser.add_argument("--stats", default=os.path.join(root, "work", "t9-all.stats.json"))
    parser.add_argument("--max-per-key", type=int, default=32)
    parser.add_argument("--max-word-len", type=int, default=10)
    parser.add_argument("--min-word-len", type=int, default=2)
    parser.add_argument("--check", action="store_true", help="compare against --out, do not write")
    args = parser.parse_args(argv)

    model = build(args)
    text = model["text"]
    digest = sha256_text(text)

    if args.check:
        current = open(args.out, "r", encoding="utf-8").read() if os.path.exists(args.out) else ""
        if current != text:
            print(f"stale: {args.out} differs (disk {len(current.encode('utf-8'))} B, expected {len(text.encode('utf-8'))} B)",
                  file=sys.stderr)
            return 1
        print(f"t9-all up to date: {model['keys']} keys / {model['words']} words, sha256 {digest}")
        return 0

    os.makedirs(os.path.dirname(args.out), exist_ok=True)
    with open(args.out, "w", encoding="utf-8", newline="\n") as handle:
        handle.write(text)

    with open(args.weights, "w", encoding="utf-8", newline="\n") as handle:
        for key, word, weight in model["weights"]:
            handle.write(f"{key}\t{word}\t{weight}\n")

    stats = {
        "out": os.path.relpath(args.out, root),
        "bytes": len(text.encode("utf-8")),
        "sha256": digest,
        "keys": model["keys"],
        "words": model["words"],
        "avgWordsPerKey": round(model["words"] / model["keys"], 4),
        "maxPerKey": args.max_per_key,
        "maxWordLen": args.max_word_len,
        "lenDist": model["len_dist"],
        "perKeyDist": model["per_key_dist"],
        "droppedByCap": model["dropped_by_cap"],
        "curated": model["curated"],
        "sources": model["source_counts"],
        "longSamples": long_samples(model),
        "singleCharNote": SINGLE_CHAR_NOTE,
    }
    with open(args.stats, "w", encoding="utf-8", newline="\n") as handle:
        json.dump(stats, handle, ensure_ascii=False, indent=2, sort_keys=True)
        handle.write("\n")

    print(f"t9-all: {stats['keys']} keys / {stats['words']} words / {stats['bytes']} B, sha256 {digest}")
    print(f"weights: {len(model['weights'])} entries -> {os.path.relpath(args.weights, root)}")
    print(f"curated: {model['curated']}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
