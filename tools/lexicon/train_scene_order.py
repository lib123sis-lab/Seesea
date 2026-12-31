# SPDX-License-Identifier: LGPL-2.1-or-later
"""Offline pairwise tie-breaker for a reviewed addition to the shared lexicon.

The target is an independent frequency preference for existing words with the
same initials. Only relative row order is exported. Device and activity data
never enter training. Run from the repository root with --check or --write.
"""
import argparse
from collections import Counter, defaultdict
from functools import lru_cache
from itertools import combinations
import json
from math import exp, log1p
import struct
from zlib import crc32

import seesea_lexicon as lex

MARK = "# 场景补录 · 同码排序由 tools/lexicon/train_scene_order.py 校验\n"


def initials(pinyin):
    return "".join(part[0] for part in pinyin.split("'"))


def contests(pairs, frequencies, reserved=()):
    # Exclude polyphonic labels from training to prevent cross-split leakage.
    groups = defaultdict(set)
    for word, pinyin in pairs:
        if (word in frequencies and word not in reserved and 2 <= len(word) <= 6
                and lex.HAN.fullmatch(word) and pinyin.count("'") == len(word) - 1):
            groups[word].add(initials(pinyin))
    buckets = defaultdict(list)
    for word, codes in groups.items():
        if len(codes) == 1:
            buckets[next(iter(codes))].append(word)
    for code, words in sorted(buckets.items()):
        # Limit the influence of exceptionally crowded two-letter buckets.
        ordered = sorted(words, key=lambda w: (-frequencies[w], w))
        if len(ordered) > 8:
            ordered = [ordered[i * (len(ordered) - 1) // 7] for i in range(8)]
        for left, right in combinations(ordered, 2):
            if frequencies[left] >= 3 * frequencies[right]:
                yield code, left, right


def unigram():
    raw = (lex.ASSETS / "ranking/word-bigram.bin").read_bytes()
    magic, version, flags, size, _, offsets, blob, _, values = struct.unpack_from("<4sHH6I", raw)
    if (magic, version, flags) != (b"WBM1", 1, 1):
        raise ValueError("WBM1 expected")
    edges = struct.unpack_from(f"<{size + 1}I", raw, offsets)
    scores = struct.unpack_from(f"<{size}h", raw, values)
    return {raw[blob + edges[i]:blob + edges[i+1]].decode(): max(0, 7 + v / 1000)
            for i, v in enumerate(scores)}


def features(words, freq=None):
    # Use component evidence for phrases not covered by either corpus.
    chars = Counter()
    spans = Counter()
    for word in sorted(set(words)):
        chars.update(word)
        spans.update(word[i:i+2] for i in range(len(word)-1))
    if freq is None:
        freq = unigram()

    @lru_cache(None)
    def encode(word):
        n = len(word)
        support = [log1p(chars[c]) for c in word]
        pairs = [word[i:i+2] for i in range(n-1)]
        pairs_seen = [log1p(spans[p]) for p in pairs]
        char_score = [freq.get(c, 0) for c in word]
        return (freq.get(word, 0) / 3, sum(char_score) / n / 4, min(char_score) / 4,
                sum(support) / n / 6, min(support) / 6,
                sum(pairs_seen) / len(pairs) / 3, min(pairs_seen) / 3,
                sum(freq.get(pair, 0) for pair in pairs) / len(pairs) / 3)
    return encode


def dot(w, v):
    return sum(a*b for a, b in zip(w, v))


def fit(differences):
    """L2-regularized pairwise logistic regression, fixed full-batch updates."""
    w = [0.0] * len(differences[0])
    for _ in range(48):
        grad = [0.0] * len(w)
        for diff in differences:
            residual = 1 / (1 + exp(dot(w, diff)))
            for i, x in enumerate(diff):
                grad[i] += residual * x
        for i in range(len(w)):
            w[i] += 2 * (grad[i] / len(differences) - 0.005 * w[i])
    return w


def differences(examples, encode):
    return [tuple(a-b for a, b in zip(encode(left), encode(right)))
            for _, left, right in examples]


def evaluate(rows, weights):
    def measure(scores):
        correct, tied = sum(s > 0 for s in scores), scores.count(0)
        return {"correct": correct, "tied": tied,
                "accuracy": round((correct + tied / 2) / len(scores), 5) if scores else None}
    return dict(whole_word=measure([row[0] for row in rows]),
                pairwise=measure([dot(weights, row) for row in rows]))


def train(reserved):
    pairs = list(lex.read_pairs())
    train_set, test_set = [], []
    for case in contests(pairs, lex.frequency(), reserved):
        (test_set if crc32(case[0].encode()) % 5 == 0 else train_set).append(case)
    train_codes = {code for code, _, _ in train_set}
    test_codes = {code for code, _, _ in test_set}
    words = {w for w, _ in pairs if w not in reserved}
    # Exclude all aliases and unlabelled members of every evaluated group
    # before counting characters or spans. WBM1 is a fixed external corpus.
    excluded = {w for w, p in pairs if w in words and initials(p) in test_codes}
    freq = unigram()
    validate = features(words - excluded, freq)
    validation_weights = fit(differences(train_set, validate))
    rows = differences(test_set, validate)
    missing = [row for row, (_, left, right) in zip(rows, test_set)
               if not freq.get(left) and not freq.get(right)]

    # Keep the established export fit and row order. Its full background
    # counts are available when scoring new words, never during evaluation.
    encode = features(words, freq)
    weights = fit(differences(train_set, encode))
    print(json.dumps(dict(train=len(train_set), held_out=len(test_set),
                          train_codes=len(train_codes), held_out_codes=len(test_codes),
                          excluded_words=len(excluded), weights=weights, validation_weights=validation_weights,
                          both_missing=dict(pairs=len(missing), **evaluate(missing, validation_weights)),
                          **evaluate(rows, validation_weights))))
    return lambda word: round(dot(weights, encode(word)), 6)


def reorder(text, score):
    if text.count(MARK) != 1:
        raise ValueError("expected one supplement")
    head, part = text.split(MARK)
    seen = {tuple(row.split("\t")[:2]) for row in head.splitlines()}
    ranked = []
    for row in part.splitlines():
        w, p, tag = row.split("\t")
        if (lex.normal(w, p) != (w, p) or (w, p) in seen or not tag.strip()
                or not lex.HAN.fullmatch(w) or not 2 <= len(w) <= 16 or len(w) != p.count("'") + 1):
            raise ValueError(row)
        seen.add((w, p))
        ranked.append((-score(w), row))
    return head + MARK + "".join(row + "\n" for _, row in sorted(ranked, key=lambda it: it[0]))


def main():
    parser = argparse.ArgumentParser()
    switch = parser.add_mutually_exclusive_group(required=True)
    switch.add_argument("--write", action="store_true")
    switch.add_argument("--check", action="store_true")
    args = parser.parse_args()
    source = lex.source("verified-vocabulary")
    text = source.read_text(encoding="utf-8")
    reserved = {w for w, _ in lex.overlay()[0]}
    result = reorder(text, train(reserved))
    if args.write:
        source.write_text(result, encoding="utf-8", newline="\n")
    elif result != text:
        raise SystemExit("stale scene supplement")


if __name__ == "__main__":
    main()
