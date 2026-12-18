#!/usr/bin/env python3
"""Rule-based Chinese spelling correction: offline feasibility check.

Builds a character bigram model from the wiki corpus, corrupts held-out sentences
with the same homophone/stroke confusion tables the app ships, and measures how far
a *pure* rule scorer (bigram log-prob + greedy local search) can recover them.

Usage:
    python tools/correction/rule_csc_eval.py [--corpus ../corpus/zhwiki.jsonl]
"""
from __future__ import annotations

import argparse
import json
import math
import random
import sys
from collections import Counter, defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / "app/src/main/assets/corrector"
T9_FULL = ROOT / "app/src/main/assets/usr/share/fcitx5/pinyin/t9-full.txt"

UNK = -9.0
MIN_GAIN = 1.2
MIN_MARGIN = 0.6
STRONG_GAIN = 1.6
STRONG_MARGIN = 0.9
RARE_MAX = 2000
FREQ_RATIO = 8.0
MAX_CANDIDATES = 4


def load_confusions(path: Path) -> dict[str, list[str]]:
    table: dict[str, set[str]] = defaultdict(set)
    if not path.is_file():
        return {}
    for line in path.read_text(encoding="utf-8").splitlines():
        parts = line.split("\t")
        if len(parts) != 2:
            continue
        a, b = parts[0].strip(), parts[1].strip()
        if len(a) != 1 or len(b) != 1:
            continue
        table[a].add(b)
        table[b].add(a)
    return {k: sorted(v) for k, v in table.items()}


def load_words(path: Path) -> set[str]:
    words: set[str] = set()
    if not path.is_file():
        return words
    for line in path.read_text(encoding="utf-8").splitlines():
        if line.startswith("#") or "=" not in line:
            continue
        _, rest = line.split("=", 1)
        parts = rest.split("|")
        for idx, part in enumerate(parts):
            if idx % 2 == 0 and 2 <= len(part) <= 4:
                words.add(part)
    return words


def is_cjk(ch: str) -> bool:
    return "\u4e00" <= ch <= "\u9fff"


def build_bigram(lines: list[str], limit_chars: int = 3_000_000) -> tuple[Counter, Counter, int]:
    uni: Counter = Counter()
    bi: Counter = Counter()
    total = 0
    for text in lines:
        if total >= limit_chars:
            break
        prev = None
        for ch in text:
            if not is_cjk(ch):
                prev = None
                continue
            uni[ch] += 1
            if prev is not None:
                bi[(prev, ch)] += 1
            prev = ch
            total += 1
    return uni, bi, total


def logprob(uni: Counter, bi: Counter, total: int, prev: str | None, cur: str, nxt: str | None) -> float:
    """Average of the two bigram log-probs that touch `cur` (add-1 smoothed)."""
    score = 0.0
    n = 0
    if prev is not None:
        score += math.log((bi[(prev, cur)] + 0.1) / (uni[prev] + 0.1 * 7000))
        n += 1
    if nxt is not None:
        score += math.log((bi[(cur, nxt)] + 0.1) / (uni[cur] + 0.1 * 7000))
        n += 1
    if n == 0:
        return UNK
    return score / n


def candidates_for(ch: str, table: dict[str, list[str]]) -> list[str]:
    out = [ch]
    for cand in table.get(ch, [])[: MAX_CANDIDATES - 1]:
        out.append(cand)
    return out


def forms_word(chars: list[str], i: int, cand: str, words: set[str]) -> bool:
    """True when placing `cand` at i creates a known 2-4 char word around it."""
    if not words:
        return True
    prev = chars[i - 1] if i > 0 else ""
    nxt = chars[i + 1] if i + 1 < len(chars) else ""
    for span in ((prev + cand), (cand + nxt)):
        if len(span) == 2 and span in words:
            return True
    prev2 = chars[i - 2] if i > 1 else ""
    next2 = chars[i + 2] if i + 2 < len(chars) else ""
    for span in ((prev2 + prev + cand), (prev + cand + nxt), (cand + nxt + next2)):
        if len(span) == 3 and span in words:
            return True
    return False


def correct(text: str, table: dict[str, list[str]], uni: Counter, bi: Counter, total: int,
            words: set[str] | None = None) -> str:
    chars = list(text)
    for _ in range(2):
        changed = False
        for i, ch in enumerate(chars):
            if not is_cjk(ch):
                continue
            prev = chars[i - 1] if i > 0 else None
            nxt = chars[i + 1] if i + 1 < len(chars) else None
            base = logprob(uni, bi, total, prev, ch, nxt)
            # Only *rare* characters are worth touching: a frequent character is almost
            # never a typo, while the symmetric confusion table happily lists 已/乙.
            if uni[ch] >= RARE_MAX:
                continue
            words = WORDS
            if words and forms_word(chars, i, ch, words):
                continue
            best, best_score, second = ch, base, -1e9
            for cand in candidates_for(ch, table):
                if cand == ch:
                    continue
                # A correction must move towards something clearly more common.
                if uni[cand] < FREQ_RATIO * uni[ch] or uni[cand] < 50:
                    continue
                if words and not forms_word(chars, i, cand, words):
                    continue
                score = logprob(uni, bi, total, prev, cand, nxt)
                if score > best_score:
                    second = best_score
                    best, best_score = cand, score
                elif score > second:
                    second = score
            gain = best_score - base
            margin = best_score - second
            accept = best != ch and gain >= MIN_GAIN and margin >= MIN_MARGIN
            # Second tier: no dictionary word around the candidate, but the bigram evidence is
            # overwhelming. Keeps recall for two-character words missing from the t9 list.
            if not accept and best != ch and gain >= STRONG_GAIN and margin >= STRONG_MARGIN:
                accept = True
            if accept:
                chars[i] = best
                changed = True
        if not changed:
            break
    return "".join(chars)


def corrupt(text: str, table: dict[str, list[str]], rate: float, rng: random.Random) -> tuple[str, list[int]]:
    chars = list(text)
    touched: list[int] = []
    for i, ch in enumerate(chars):
        if not is_cjk(ch) or rng.random() >= rate:
            continue
        pool = table.get(ch)
        if not pool:
            continue
        chars[i] = rng.choice(pool)
        touched.append(i)
    return "".join(chars), touched


WORDS: set[str] = set()


def main() -> int:
    global WORDS
    ap = argparse.ArgumentParser()
    ap.add_argument("--corpus", default=str(ROOT.parent / "corpus/zhwiki.jsonl"))
    ap.add_argument("--sentences", type=int, default=200)
    ap.add_argument("--rate", type=float, default=0.04)
    ap.add_argument("--seed", type=int, default=20261129)
    args = ap.parse_args()

    pinyin = load_confusions(ASSETS / "same_pinyin.tsv")
    stroke = load_confusions(ASSETS / "same_stroke.tsv")
    table: dict[str, list[str]] = defaultdict(set)
    for src in (pinyin, stroke):
        for k, vs in src.items():
            table[k].update(vs)
    table = {k: sorted(v) for k, v in table.items()}
    print(f"confusion chars: {len(table)}")
    WORDS = load_words(T9_FULL)
    print(f"word list: {len(WORDS)}")

    corpus = Path(args.corpus)
    if not corpus.is_file():
        print(f"missing corpus: {corpus}", file=sys.stderr)
        return 2

    sentences: list[str] = []
    head: list[str] = []
    with corpus.open(encoding="utf-8") as fh:
        for idx, line in enumerate(fh):
            try:
                text = json.loads(line).get("completion", "")
            except json.JSONDecodeError:
                continue
            text = "".join(ch for ch in text if is_cjk(ch) or ch in "，。！？")
            if idx < 60000:
                head.append(text)
                continue
            # wiki paragraphs are long; slice them into 24-char windows so each sample
            # looks like a single composed sentence.
            for start in range(0, max(0, len(text) - 24), 12):
                window = text[start:start + 24]
                if len(window) == 24 and all(is_cjk(c) for c in window):
                    sentences.append(window)
                    if len(sentences) >= args.sentences:
                        break
            if len(sentences) >= args.sentences:
                break

    print(f"held-out sentences: {len(sentences)}")
    uni, bi, total = build_bigram(head)
    print(f"bigram model: {len(uni)} chars, {len(bi)} bigrams, {total} tokens")

    rng = random.Random(args.seed)
    total_chars = 0
    baseline_ok = 0
    corrected_ok = 0
    touched_total = 0
    touched_fixed = 0
    clean_changed = 0
    clean_chars = 0
    exact_before = 0
    exact_after = 0

    for text in sentences:
        broken, touched = corrupt(text, table, args.rate, rng)
        fixed = correct(broken, table, uni, bi, total)
        total_chars += len(text)
        baseline_ok += sum(1 for a, b in zip(broken, text) if a == b)
        corrected_ok += sum(1 for a, b in zip(fixed, text) if a == b)
        touched_total += len(touched)
        touched_fixed += sum(1 for i in touched if i < len(fixed) and fixed[i] == text[i])
        exact_before += int(broken == text)
        exact_after += int(fixed == text)
        untouched = correct(text, table, uni, bi, total)
        clean_chars += len(text)
        clean_changed += sum(1 for a, b in zip(untouched, text) if a != b)

    def pct(a: int, b: int) -> str:
        return f"{100.0 * a / b:.2f}%" if b else "n/a"

    print(f"char accuracy  broken {pct(baseline_ok, total_chars)} -> fixed {pct(corrected_ok, total_chars)}")
    print(f"corrupted chars recovered: {pct(touched_fixed, touched_total)} ({touched_fixed}/{touched_total})")
    print(f"sentence exact: {pct(exact_before, len(sentences))} -> {pct(exact_after, len(sentences))}")
    print(f"false changes on clean text: {pct(clean_changed, clean_chars)} ({clean_changed}/{clean_chars})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
