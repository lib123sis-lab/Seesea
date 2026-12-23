# SPDX-License-Identifier: LGPL-2.1-or-later
"""Fit a shared single-character score from fusion_replay TSV. No stroke or glyph IDs in weights."""
import argparse
import re
from pathlib import Path

import numpy as np


def scores(column):
    return {ch: float(value) for ch, value in re.findall(r"(.):([\d.eE+-]+)", column)}


def features(ch, tracks, images, shapes):
    first, second = list(tracks)[:2]
    gap = tracks[first] - tracks[second]
    leader = ch == first
    return [leader, leader * tracks[first], leader * gap, ch in tracks,
            images.get(ch, 0), ch in images, ch in shapes, ch == shapes[:1],
            ch == shapes]


def samples(path):
    for line in path.read_text(encoding="utf8").splitlines():
        split, gold, kind, track, image, shapes, old, current = line.split("\t")
        if kind != "single" or not (split.startswith(("median-", "joined-")) or split == "casia-train"):
            continue
        tracks, images = scores(track), scores(image)
        if len(tracks) < 2 or not images or not shapes:
            continue
        words = old[:4]
        if gold not in words or len(words) < 2:
            continue
        x = np.array([features(ch, tracks, images, shapes) for ch in words])
        yield x, words.index(gold)


def train(path):
    # Conditional logit with ridge regularisation. Each glyph contributes one
    # softmax choice, regardless of the number of plausible alternatives.
    rows = list(samples(path))
    if not rows:
        raise ValueError("No eligible training samples (test data cannot train this model)")
    w = np.zeros(9)
    for _ in range(15):
        gradient = w.copy()
        hessian = np.eye(len(w))
        for x, y in rows:
            logits = x @ w
            p = np.exp(logits - logits.max())
            p /= p.sum()
            mean = p @ x
            gradient += mean - x[y]
            hessian += x.T @ (p[:, None] * x) - np.outer(mean, mean)
        step = np.linalg.solve(hessian, gradient)
        w -= step
        if np.linalg.norm(step) < 1e-7:
            break
    print(len(rows), w.round(3))
    return w.round(3)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("tsv", type=Path)
    train(parser.parse_args().tsv)
