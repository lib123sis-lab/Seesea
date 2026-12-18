#!/usr/bin/env python3
"""Mine new 2-4 character words from raw wiki text (apriori n-grams).

The existing dictionaries are saturated (see docs/development-v058/T9-VOCAB-EXPANSION.md):
2.66M unique words. This script looks for words the dictionaries miss by
counting character n-grams and keeping only those that are (a) frequent,
(b) cohesive with their own prefix/suffix n-grams, and (c) absent from the
current t9 lexicon.

Output is a `word<TAB>pinyin<TAB>score` source file that
`tools/gen_t9_all.py --extra` merges into the built table.
"""
from __future__ import annotations

import argparse
import json
import math
import re
import sys
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
DEFAULT_CORPUS = ROOT.parent / "corpus/zhwiki.jsonl"
FUNCTION_CHARS = set("的了着是在和与及或等把被让给向从对为以就都也还很更最不没一上下中个这那些什么吗呢吧啊")

CJK_RE = re.compile(r"[\u4e00-\u9fff]+")


def han_lines(path: Path, max_mb: int):
    limit = max_mb * 1024 * 1024
    used = 0
    with path.open(encoding="utf-8") as fh:
        for line in fh:
            try:
                body = json.loads(line).get("completion", "")
            except json.JSONDecodeError:
                continue
            used += len(body.encode("utf-8"))
            for run in CJK_RE.findall(body):
                if len(run) >= 4:
                    yield run
            if used >= limit:
                return


def lexicon_words() -> set[str]:
    words: set[str] = set()
    for rel in (
        "app/src/main/assets/usr/share/fcitx5/pinyin/t9-full.txt",
        "app/src/main/assets/usr/share/fcitx5/pinyin/t9-index.txt",
        "tools/t9_curated.tsv",
        "app/src/main/assets/ranking/common-phrases.tsv",
    ):
        path = ROOT / rel
        if not path.is_file():
            continue
        for line in path.read_text(encoding="utf-8", errors="ignore").splitlines():
            line = line.strip()
            if not line or line.startswith("#"):
                continue
            # t9-full is `digits=word|pinyin|word|pinyin...`, t9-index is
            # `digits=word|word...`; keeping only CJK tokens handles both.
            body = line.split("=", 1)[-1]
            for token in body.split("|"):
                token = token.strip()
                if len(token) >= 2 and all("\u4e00" <= ch <= "\u9fff" for ch in token):
                    words.add(token)
    return words


def count_bigrams(runs, keep=None):
    out: Counter = Counter()
    for run in runs:
        for i in range(len(run) - 1):
            gram = run[i:i + 2]
            out[gram] += 1
    return out


def count_trigrams(runs, bigrams, threshold):
    out: Counter = Counter()
    for run in runs:
        for i in range(len(run) - 2):
            a, b = run[i:i + 2], run[i + 1:i + 3]
            if bigrams.get(a, 0) < threshold or bigrams.get(b, 0) < threshold:
                continue
            out[run[i:i + 3]] += 1
    return out


def count_quads(runs, trigrams, threshold):
    out: Counter = Counter()
    for run in runs:
        for i in range(len(run) - 3):
            a, b = run[i:i + 3], run[i + 1:i + 4]
            if trigrams.get(a, 0) < threshold or trigrams.get(b, 0) < threshold:
                continue
            out[run[i:i + 4]] += 1
    return out


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--corpus", default=str(DEFAULT_CORPUS))
    ap.add_argument("--max-mb", type=int, default=80)
    ap.add_argument("--min-bigram", type=int, default=40)
    ap.add_argument("--min-trigram", type=int, default=25)
    ap.add_argument("--min-quad", type=int, default=15)
    ap.add_argument("--cohesion", type=float, default=0.06)
    ap.add_argument("--limit", type=int, default=0, help="stop after N new words")
    ap.add_argument("--out", default=str(ROOT / "tools/t9/t9_wiki_extra.tsv"))
    args = ap.parse_args()

    def runs():
        return list(han_lines(Path(args.corpus), args.max_mb))

    # Two passes on the corpus: counting, then emission (the corpus is big but
    # the JSON decode is the only expensive part, so keep it in memory).
    corpus = runs()
    total = sum(len(r) for r in corpus)
    bigrams = count_bigrams(corpus)
    bigrams = Counter({k: v for k, v in bigrams.items() if v >= args.min_bigram})
    trigrams = count_trigrams(corpus, bigrams, args.min_bigram)
    trigrams = Counter({k: v for k, v in trigrams.items() if v >= args.min_trigram})
    quads = count_quads(corpus, trigrams, args.min_trigram)
    quads = Counter({k: v for k, v in quads.items() if v >= args.min_quad})
    print(f"grams: 2={len(bigrams)} 3={len(trigrams)} 4={len(quads)} chars={total}", file=sys.stderr)

    existing = lexicon_words()
    candidates: list[tuple[str, int, int]] = []  # (word, count, min_part)

    def consider(word: str, count: int, parts: list[int]):
        if word in existing:
            return
        if word[0] in FUNCTION_CHARS or word[-1] in FUNCTION_CHARS:
            return
        if len(set(word)) == 1:
            return
        parts_min = min(parts)
        if count < parts_min * args.cohesion:
            return
        candidates.append((word, count, parts_min))

    for gram, count in bigrams.items():
        consider(gram, count, [count])
    for gram, count in trigrams.items():
        consider(gram, count, [bigrams.get(gram[:2], 0), bigrams.get(gram[1:], 0)])
    for gram, count in quads.items():
        consider(gram, count, [trigrams.get(gram[:3], 0), trigrams.get(gram[1:], 0)])

    # Boundary branching: a real word can be preceded and followed by many
    # different characters; a fragment like "部水" is almost always glued to
    # "干" on the left and something else on the right. Requiring several
    # distinct neighbours on both sides removes most n-gram noise.
    stats = {word: [count, 0, set(), set()] for word, count, _ in candidates}
    for run in corpus:
        length = len(run)
        for i in range(length):
            for size in (2, 3, 4):
                if i + size > length:
                    break
                entry = stats.get(run[i:i + size])
                if entry is None:
                    continue
                entry[1] += 1
                if i > 0:
                    entry[2].add(run[i - 1])
                if i + size < length:
                    entry[3].add(run[i + size])

    def keep(word: str, min_left: int, min_right: int) -> bool:
        _count, _df, left, right = stats[word]
        return len(left) >= min_left and len(right) >= min_right

    def qualified(word: str, count: int) -> bool:
        size = len(word)
        if size == 2:
            return count >= 200 and keep(word, 8, 8)
        if size == 3:
            return count >= 80 and keep(word, 5, 5)
        return count >= 50 and keep(word, 5, 5)

    candidates = [item for item in candidates if qualified(item[0], item[1])]

    from pypinyin import lazy_pinyin, Style
    candidates.sort(key=lambda item: -item[1])
    if args.limit:
        candidates = candidates[:args.limit]

    written = 0
    with open(args.out, "w", encoding="utf-8", newline="\n") as fh:
        for word, count, _ in candidates:
            syllables = lazy_pinyin(word, style=Style.NORMAL, errors="ignore")
            if len(syllables) != len(word) or not all(s.isascii() and s.isalpha() for s in syllables):
                continue
            score = math.log10(count) - math.log10(max(1, total))
            fh.write(word + "\t" + "'".join(syllables) + "\t" + f"{score:.4f}" + "\n")
            written += 1
    print(f"wrote {written} new words -> {args.out}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main())
