# SPDX-License-Identifier: LGPL-2.1-or-later
"""Train directional weights for Seesea. Never export original sample trajectories."""
import argparse
import struct
from pathlib import Path

import numpy as np

from casia_pot import writers, samples, traces


def feature(strokes):
    # Soft spatial and orientation bins. Ignore pen lifts, scale and stroke order.
    points = np.asarray([p for line in strokes for p in line], dtype=np.float32)
    points -= points.min(axis=0)
    extent = points.max(axis=0)
    points = (points - extent * .5) * (7.0 / np.maximum(extent, extent.max() * .5 + 1e-5)) + 4
    steps = np.diff(points, axis=0)
    ends = np.cumsum([len(line) for line in strokes])
    steps[ends[:-1]-1] = 0
    x, y = (points[:-1] + steps * .5).T
    dx, dy = steps.T
    mass = np.hypot(dx, dy)
    if np.any(mass > 1):
        counts = np.where(mass > 1, np.minimum(20, np.ceil(mass*2)), 1).astype(int)
        idx = np.repeat(np.arange(len(counts)), counts)
        offset = (np.arange(len(idx)) - (np.cumsum(counts)-counts)[idx] + .5) / counts[idx] - .5
        dx, dy = dx[idx], dy[idx]
        x, y = x[idx] + dx*offset, y[idx] + dy*offset
        mass = mass[idx]/counts[idx]
    angle = np.arctan2(dy, dx) * (4 / np.pi)
    u, v, a = (np.floor(z).astype(np.int32) for z in (x, y, angle))
    out = np.zeros(9*9*8)
    for i, wx in ((u, 1-(x-u)), (u+1, x-u)):
        for j, wy in ((v, 1-(y-v)), (v+1, y-v)):
            idx = (j*9+i)*8
            weight = mass * wx * wy
            out += np.bincount(idx+a%8, weight*(1-(angle-a)), minlength=out.size)
            out += np.bincount(idx+(a+1)%8, weight*(angle-a), minlength=out.size)
    return np.sqrt(out / max(out.sum(), 1e-6)).astype(np.float32)


def normalize(x):
    return x / np.maximum(np.linalg.norm(x, axis=1, keepdims=True), 1e-6)


def fit(archive, expanded=None):
    x, y = [], []
    sources = [(archive, 16, 1001, 1240)]
    if expanded:
        sources = [(archive, 36, 1001, 1240),
                   (expanded / "1.0Train.zip", 20, 1, 420),
                   (expanded / "1.2Train.zip", 24, 501, 740)]
    seen = set()
    for source, count, first, last in sources:
        for writer, data in writers(source, count):
            if not first <= writer <= last or writer in seen:
                raise ValueError("Unexpected or duplicate training writer")
            seen.add(writer)
            for glyph, ink in samples(data):
                x.append(feature(ink))
                y.append(glyph)
        print(source.name, len(seen), len(x), len(set(y)), flush=True)
    x = np.asarray(x)
    labels, ids, counts = np.unique(y, return_inverse=True, return_counts=True)
    means = np.zeros((len(labels), x.shape[1]), np.float32)
    np.add.at(means, ids, x)
    means /= counts[:, None]
    residual = x-means[ids]
    cov = residual.T @ residual / len(x)
    eig, basis = np.linalg.eigh(cov)
    projection = basis * np.maximum(eig + .00035, .00035)**(-.5)
    print("train", len(x), "classes", len(labels), flush=True)
    return labels, means, projection


def export(model, path):
    labels, means, projection = model
    center = means.mean(axis=0)
    weights = normalize((means-center) @ projection)
    scale = np.max(np.abs(weights)) / 127
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("wb") as out:
        out.write(struct.pack(">IIf", 0x53444931, len(labels), scale))
        out.write(center.astype(">f4").tobytes())
        out.write(projection.T.astype(">f4").tobytes())
        out.write(np.array([ord(ch) for ch in labels], dtype=">i4").tobytes())
        out.write(np.rint(weights / scale).astype("int8").tobytes())


def evaluate(archive, replay, model):
    labels, means, projection = model
    rows = list(traces(archive, "test"))
    gold = np.array([g for _, g, ink in rows])
    x = np.asarray([feature(ink) for _, g, ink in rows])
    mu = means.mean(axis=0)
    scores = normalize((x-mu) @ projection) @ normalize((means-mu) @ projection).T
    top = np.argsort(-scores, axis=1)[:, :5]
    preds = labels[top]
    print("directional", len(rows), (preds[:, 0] == gold).sum(), (preds == gold[:, None]).any(axis=1).sum())
    if not replay:
        return
    lines = replay.read_text(encoding="utf8").splitlines()
    if len(lines) != len(rows):
        raise ValueError("Mismatched test size")
    old1 = old5 = new1 = new5 = won = lost = 0
    for i, line in enumerate(lines):
        group, glyph, kind, _, image, _, _, words = line.split("\t")
        if group != "casia-test" or glyph != gold[i]:
            raise ValueError("Mismatched writer or sample order")
        best, runner = top[i, :2]
        margin = scores[i, best] - scores[i, runner]
        strong = bool(words) and image.startswith(words[0] + ":") and float(image[2:].split(",")[0]) >= .85
        proposal = preds[i, 0]
        promote = margin >= .05 and not strong and kind == "single"
        prefix = [] if promote else list(words[:1])
        combined = list(dict.fromkeys(prefix + [proposal] + list(words[:3]) + list(preds[i]) + list(words)))
        if kind != "single" or not words:
            combined = list(words)
        old1 += words.startswith(glyph)
        old5 += glyph in words[:5]
        new1 += combined[:1] == [glyph]
        new5 += glyph in combined[:5]
        won += not words.startswith(glyph) and combined[:1] == [glyph]
        lost += words.startswith(glyph) and combined[:1] != [glyph]
    print("baseline", old1, old5, "fusion", new1, new5, "won/lost", won, lost)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("train", type=Path)
    parser.add_argument("test", type=Path)
    parser.add_argument("--replay", type=Path)
    parser.add_argument("--export", type=Path, help="Output asset directory (contains handwriting/directional.bin)")
    parser.add_argument("--expanded", type=Path, help="Directory with 1.0Train.zip and 1.2Train.zip")
    args = parser.parse_args()
    model = fit(args.train, args.expanded)
    if args.export:
        export(model, args.export / "handwriting" / "directional.bin")
    evaluate(args.test, args.replay, model)
