# SPDX-License-Identifier: LGPL-2.1-or-later
"""Fit a small pen-lift count model. No images, labels or weights are exported.

Training minimizes count error without treating inferred cuts as ground truth.
This is a diagnostic, not a substitute for top-1/top-5 recognition replay.
"""
from pathlib import Path
from zipfile import ZipFile
import argparse
import json
import numpy as np
from line_counts import samples


def records(root, split):
    for version in ("2.0", "2.1", "2.2"):
        with ZipFile(root / f"{version}{split}.zip") as archive:
            for entry in archive.infolist():
                if entry.filename.lower().endswith(".wptt"):
                    yield from samples(archive.read(entry), include_label=True)


def features(ink):
    points = [p for line in ink for p in line]
    h = max(1, max(y for x, y in points) - min(y for x, y in points))
    low = np.array([min(x for x, y in line) for line in ink]) / h
    high = np.array([max(x for x, y in line) for line in ink]) / h
    right = np.maximum.accumulate(high)[:-1]
    left = np.minimum.accumulate(low[::-1])[::-1][1:]
    gap = left - right
    jump = np.array([(b[0][0] - a[-1][0]) / h for a, b in zip(ink, ink[1:])])
    spacing = low[1:] - high[:-1]
    center = np.diff((low + high) / 2)
    end = np.minimum(right - min(low), max(high) - left)
    return np.column_stack((np.ones_like(gap), gap, np.maximum(gap, 0),
        jump, spacing, center, np.minimum(end, .5), (gap > 0).astype(float),
        np.abs(jump), np.minimum(gap, -.15), np.maximum(center, .5)))


def train(rows):
    xs = [features(ink) for _, ink in rows]
    x = np.vstack(xs)
    starts = np.cumsum([0] + list(map(len, xs[:-1])))
    targets = np.array([len(label) - 1 for label, _ in rows])
    # Regularized Gauss-Newton on the predicted number of cuts per line.
    anchor = np.array([-1., 10., 0., 1., 1., 1., 0., 0., 0., 0., 0.])
    w = anchor.copy()
    for _ in range(30):
        prob = 1 / (1 + np.exp(-np.clip(x @ w, -30, 30)))
        residual = targets - np.add.reduceat(prob, starts)
        jac = np.add.reduceat(x * (prob * (1 - prob))[:, None], starts, axis=0)
        w += .4 * np.linalg.solve(jac.T @ jac + np.eye(len(w)) * .2,
                                   jac.T @ residual + .2 * (anchor - w))
    return w


def cuts(w, ink):
    logits = features(ink) @ w
    n = round(float(np.sum(1 / (1 + np.exp(-np.clip(logits, -30, 30))))))
    return sorted((np.argsort(-logits)[:min(n, 5)] + 1).tolist()) + [len(ink)]


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("root", type=Path)
    root = parser.parse_args().root
    training = list(records(root, "Train"))
    weights = train(training)
    for group, rows in (("Train", training), ("Test", list(records(root, "Test")))):
        errors = [len(cuts(weights, ink)) - len(label) for label, ink in rows]
        print(json.dumps(dict(split=group, n=len(errors), exact=errors.count(0),
                              over=sum(v > 0 for v in errors), under=sum(v < 0 for v in errors))))
