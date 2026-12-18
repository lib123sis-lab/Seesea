#!/usr/bin/env python3
"""Scores held-out text and a few discriminative pairs with an exported word LM.

The Android side only needs next-word log-probabilities; this script exists to answer two
questions before shipping a model: how much better is the new one on held-out text, and does it
prefer the natural word sequence in the cases users complained about ("行吧" not "星爸").
"""
import argparse
import json
import math
import os
import re
import sys

import numpy as np
import onnxruntime as ort

CJK = re.compile(r"[\u3400-\u9fff]")


def load_vocab(path):
    words = []
    with open(path, encoding="utf-8") as handle:
        for line in handle:
            line = line.rstrip("\n")
            if line:
                words.append(line.split("\t")[0])
    return words


def tokenize(text, vocab_set, max_len=6):
    """Forward maximum matching with the model's own vocabulary (no external dictionary)."""
    out = []
    i = 0
    while i < len(text):
        matched = None
        for size in range(min(max_len, len(text) - i), 0, -1):
            piece = text[i:i + size]
            if piece in vocab_set:
                matched = piece
                break
        if matched is None:
            matched = text[i]
        out.append(matched)
        i += len(matched)
    return out


class Model:
    def __init__(self, model_path, vocab_path, seq=32):
        self.session = ort.InferenceSession(model_path, providers=["CPUExecutionProvider"])
        self.input_name = self.session.get_inputs()[0].name
        self.vocab = load_vocab(vocab_path)
        self.index = {word: i for i, word in enumerate(self.vocab)}
        self.seq = seq

    def score(self, words):
        """Average log10 probability of each target word given its prefix."""
        ids = [self.index.get(word, -1) for word in words]
        ids = [1 if i < 0 else i for i in ids]
        ids = [i if i < len(self.vocab) else 1 for i in ids]
        total = 0.0
        counted = 0
        for start in range(0, len(ids), self.seq):
            chunk = ids[start:start + self.seq]
            padded = chunk + [0] * (self.seq - len(chunk))
            logits = self.session.run(None, {self.input_name: np.array([padded], dtype=np.int64)})[0]
            logits = logits[0].astype(np.float64)
            for pos in range(len(chunk)):
                if pos == 0:
                    continue
                target = chunk[pos]
                row = logits[pos - 1]
                row = row - row.max()
                logp = row[target] - math.log(np.exp(row).sum())
                total += logp / math.log(10.0)
                counted += 1
        return total / counted if counted else 0.0


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--model", required=True)
    parser.add_argument("--vocab", required=True)
    parser.add_argument("--corpus", default="../corpus/zhwiki.jsonl")
    parser.add_argument("--lines", type=int, default=200)
    args = parser.parse_args()

    model = Model(args.model, args.vocab)
    vocab_set = set(model.vocab)

    pairs = [
        (["行", "吧"], ["星", "爸"]),
        (["不是", "很", "理解"], ["不是", "很", "理解", "啊"]),
        (["你好"], ["尼", "好"]),
        (["这个"], ["这", "个"]),
        (["我们", "今天", "去", "杭州"], ["我们", "今天", "去", "汉", "州"]),
    ]
    for good, bad in pairs:
        print("%-28s %8.3f   %-24s %8.3f" % (" ".join(good), model.score(good), " ".join(bad), model.score(bad)))

    total = 0.0
    tokens = 0
    lines = 0
    with open(args.corpus, encoding="utf-8") as handle:
        for line in handle:
            if lines >= args.lines:
                break
            try:
                row = json.loads(line)
            except Exception:
                continue
            text = row.get("completion") or ""
            if not text or not CJK.search(text):
                continue
            words = tokenize(text, vocab_set)
            if len(words) < 3:
                continue
            total += model.score(words) * (len(words) - 1)
            tokens += len(words) - 1
            lines += 1
    print("held-out lines=%d tokens=%d avg log10 P=%.4f ppl=%.1f" % (
        lines, tokens, total / tokens if tokens else 0.0,
        10 ** (-(total / tokens)) if tokens else 0.0))


if __name__ == "__main__":
    sys.exit(main())
