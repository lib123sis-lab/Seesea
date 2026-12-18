#!/usr/bin/env python3
"""Host-side estimate of the H3 two-path handwriting ranking.

This mirrors InkGeometry.normalize, NeuralModel.raster, SingleGlyphDecoder and
HandwritingFusion closely enough to compare Zinnia-only / CTC-only / fused top-1
and top-5 on the checked-in corpus. It is a host CPU estimate, not a device
measurement; Android rasterization uses Canvas anti-aliasing and the device
session uses a different ORT build.
"""
import argparse
import gzip
import json
import math
import statistics
import struct
import time

import numpy as np
import onnxruntime as ort
from PIL import Image, ImageDraw

MAGIC = 0x0EF71821
MAX_FEATURE = 2000050
TRACK_WEIGHT = 0.55
IMAGE_WEIGHT = 0.45
TEMPERATURE = 2.0
LIMIT = 20


class Zinnia:
    def __init__(self, path):
        data = open(path, "rb").read()
        if len(data) < 12:
            raise ValueError("truncated")
        magic, version = struct.unpack_from("<II", data, 0)
        if (magic ^ MAGIC) != len(data) or version != 1:
            raise ValueError("invalid header")
        count = struct.unpack_from("<I", data, 8)[0]
        self.labels = []
        self.biases = np.zeros(count, dtype=np.float32)
        self.offsets = np.zeros(count + 1, dtype=np.int64)
        pos = 12
        nnz = 0
        raw = []
        for i in range(count):
            label = data[pos:pos + 16].split(b"\0", 1)[0]
            pos += 16
            self.labels.append(label.decode("utf-8"))
            self.biases[i] = struct.unpack_from("<f", data, pos)[0]
            pos += 4
            self.offsets[i] = nnz
            while True:
                index = struct.unpack_from("<i", data, pos)[0]
                pos += 4
                if index == -1:
                    break
                weight = struct.unpack_from("<f", data, pos)[0]
                pos += 4
                raw.append((index, weight))
                nnz += 1
            pos += 4  # per-label trailing word in the shipped model
        if pos != len(data):
            raise ValueError("unexpected stroke model length %d != %d" % (pos, len(data)))
        self.offsets[count] = nnz
        arr = np.array(raw, dtype=np.float64)
        self.indices = arr[:, 0].astype(np.int64)
        self.weights = arr[:, 1].astype(np.float32)

    def classify(self, strokes, limit):
        if not strokes or len(strokes) > 50:
            return []
        f = np.zeros(MAX_FEATURE + 1, dtype=np.float32)
        f[0] = 1.0
        prev = None
        for sid, stroke in enumerate(strokes):
            vertex(f, sid, stroke, 0, len(stroke) - 1, 0)
            if prev is not None:
                basic(f, 100000 + sid * 1000, prev, stroke[0])
            prev = stroke[-1]
        f[2000000] = len(strokes)
        f[2000000 + len(strokes)] = 10.0
        contrib = self.weights * f[self.indices]
        scores = self.biases + np.add.reduceat(contrib, self.offsets[:-1])
        order = np.argsort(-scores)[:limit]
        return [(self.labels[i], float(scores[i])) for i in order]


def basic(f, o, a, b):
    dx, dy = b[0] - a[0], b[1] - a[1]
    f[o + 1] = 10 * math.hypot(dx, dy)
    f[o + 2] = math.atan2(dy, dx)
    f[o + 3] = 10 * (a[0] - 0.5)
    f[o + 4] = 10 * (a[1] - 0.5)
    f[o + 5] = 10 * (b[0] - 0.5)
    f[o + 6] = 10 * (b[1] - 0.5)
    f[o + 7] = math.atan2(a[1] - 0.5, a[0] - 0.5)
    f[o + 8] = math.atan2(b[1] - 0.5, b[0] - 0.5)
    ax, ay, bx, by = a[0] - 0.5, a[1] - 0.5, b[0] - 0.5, b[1] - 0.5
    f[o + 9] = 10 * math.sqrt(ax * ax + ay * ay)
    f[o + 10] = 10 * math.sqrt(bx * bx + by * by)
    f[o + 11] = 5 * dx
    f[o + 12] = 5 * dy


def vertex(f, sid, s, first, last, node):
    if node > 50:
        return
    basic(f, sid * 1000 + 20 * node, s[first], s[last])
    if first == last:
        return
    a = s[last][0] - s[first][0]
    b = s[last][1] - s[first][1]
    c = s[last][1] * s[first][0] - s[last][0] * s[first][1]
    best, best_d = first, -1.0
    for i in range(first, last):
        d = abs(a * s[i][1] - b * s[i][0] + c)
        if d > best_d:
            best_d, best = d, i
    dist = best_d * best_d / (a * a + b * b) if (a * a + b * b) else 0.0
    if dist > 0.001 and first < best < last:
        vertex(f, sid, s, first, best, node * 2 + 1)
        vertex(f, sid, s, best, last, node * 2 + 2)


def normalize(strokes):
    xs = [p[0] for s in strokes for p in s]
    ys = [p[1] for s in strokes for p in s]
    extent = max(max(xs) - min(xs), max(ys) - min(ys))
    if extent < 3:
        raise ValueError("Write a larger glyph")
    scale = 0.8 / extent
    cx = (min(xs) + max(xs)) / 2.0
    cy = (min(ys) + max(ys)) / 2.0
    return [[[(p[0] - cx) * scale + 0.5, (p[1] - cy) * scale + 0.5] for p in s] for s in strokes]


def raster(normalized):
    image = Image.new("L", (192, 192), 255)
    draw = ImageDraw.Draw(image)
    for stroke in normalized:
        pts = [(p[0] * 192.0, p[1] * 192.0) for p in stroke]
        if len(pts) == 1:
            x, y = pts[0]
            draw.ellipse([x - 4.5, y - 4.5, x + 4.5, y + 4.5], fill=0)
        else:
            draw.line(pts, fill=0, width=9, joint="curve")
    small = image.resize((48, 48), Image.BILINEAR)
    arr = np.asarray(small, dtype=np.float32) / 127.5 - 1.0
    return np.repeat(arr[None, None, :, :], 3, axis=1)


def is_han(cp):
    return 0x3400 <= cp <= 0x9FFF or 0x20000 <= cp <= 0x323AF


def ctc_glyph(probs, alphabet, min_prob=0.015, min_best=0.05, min_rel=0.05, max_candidates=12):
    frames = probs[0]
    blank_log = float(np.log(np.maximum(frames[:, 0], 1e-12)).sum())
    blank = math.exp(blank_log)
    ranked = []
    total = 0.0
    for c in range(1, len(alphabet)):
        label = alphabet[c]
        if len(label) != 1 or not is_han(ord(label)):
            continue
        logp = np.log(np.maximum(frames[:, c], 1e-12))
        b = np.log(np.maximum(frames[:, 0], 1e-12))
        before = 0.0
        inside = -math.inf
        after = -math.inf
        for t in range(len(frames)):
            nxt_after = logadd(inside, after) + b[t]
            next_inside = logadd(before, inside) + logp[t]
            before += b[t]
            inside, after = next_inside, nxt_after
        prob = math.exp(logadd(inside, after))
        total += prob
        if prob >= min_prob:
            ranked.append((label, prob))
    ranked.sort(key=lambda kv: -kv[1])
    if not ranked or ranked[0][1] < min_best or ranked[0][1] <= blank * 1.2 or total < 0.1:
        return [], blank, total
    floor = ranked[0][1] * min_rel
    return [kv for kv in ranked if kv[1] >= floor][:max_candidates], blank, total


def logadd(a, b):
    if a == -math.inf:
        return b
    if b == -math.inf:
        return a
    hi, lo = max(a, b), min(a, b)
    return hi + math.log1p(math.exp(lo - hi))


def softmax(scores, temperature=TEMPERATURE):
    if not scores:
        return []
    m = max(scores)
    exps = [math.exp((s - m) / temperature) for s in scores]
    s = sum(exps)
    return [e / s for e in exps] if s > 0 else [1.0 / len(scores)] * len(scores)


def fuse(track, image, temperature=TEMPERATURE):
    if not track and not image:
        return []
    seen = {}
    for i, (text, score) in enumerate(track):
        seen.setdefault(text, [0.0, 0.0])
    track_probs = softmax([s for _, s in track], temperature)
    for (text, _), p in zip(track, track_probs):
        seen[text][0] = p
    img_total = sum(p for _, p in image)
    for text, p in image:
        seen.setdefault(text, [0.0, 0.0])
        seen[text][1] = p / img_total if img_total else 0.0
    w = TRACK_WEIGHT + IMAGE_WEIGHT
    fused = [(t, v[0], v[1], TRACK_WEIGHT / w * v[0] + IMAGE_WEIGHT / w * v[1]) for t, v in seen.items()]
    total = sum(x[3] for x in fused)
    fused = [(t, tt, ii, f, f / total if total else 0.0) for (t, tt, ii, f) in fused]
    fused.sort(key=lambda x: (-x[3], -x[1], -x[2], x[0]))
    return fused[:LIMIT]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--corpus", default="tests/handwriting/data/corpus-v045.json.gz")
    ap.add_argument("--zinnia", default="app/src/main/assets/handwriting/handwriting-zh_CN.model")
    ap.add_argument("--rec", default="app/src/main/assets/handwriting/rec.onnx")
    ap.add_argument("--characters", default="app/src/main/assets/handwriting/characters.txt")
    ap.add_argument("--groups", default="development,heldout")
    ap.add_argument("--limit", type=int, default=0)
    ap.add_argument("--temperature", type=float, default=TEMPERATURE)
    ap.add_argument("--out", default="")
    args = ap.parse_args()

    groups = set(args.groups.split(","))
    corpus = json.load(gzip.open(args.corpus, "rt", encoding="utf-8"))["samples"]
    samples = [s for s in corpus if s.get("group") in groups and len(s["name"]) == 1]
    if args.limit:
        samples = samples[: args.limit]

    alphabet = [""] + open(args.characters, encoding="utf-8").read().splitlines() + [" "]
    with open(args.characters, encoding="utf-8") as f:
        lines = f.read().splitlines()
    alphabet = [""] + lines + [" "]

    zinnia = Zinnia(args.zinnia)
    sess = ort.InferenceSession(args.rec, providers=["CPUExecutionProvider"])

    rows = []
    for sample in samples:
        strokes = sample["strokes"]
        gold = sample["name"]
        row = {"gold": gold, "group": sample["group"]}
        try:
            normalized = normalize(strokes)
        except ValueError:
            continue
        t0 = time.perf_counter()
        track = zinnia.classify(normalized, LIMIT)
        row["track_ms"] = (time.perf_counter() - t0) * 1000
        t0 = time.perf_counter()
        probs = sess.run(None, {"x": raster(normalized)})[0]
        row["image_ms"] = (time.perf_counter() - t0) * 1000
        image, blank, total = ctc_glyph(probs, alphabet)
        row["blank"] = blank
        row["total"] = total
        fused = fuse(track, [(t, p) for t, p in image], args.temperature)
        row["track_top"] = [t for t, _ in track[:5]]
        row["image_top"] = [t for t, _ in image[:5]]
        row["fused_top"] = [t for t, *_ in fused[:5]]
        row["fused_share"] = fused[0][4] if fused else 0.0
        row["track_only"] = len(image) == 0
        row["image_only"] = len(track) == 0
        rows.append(row)

    def rate(key, k):
        return sum(1 for r in rows if r["gold"] in r[key][:k]) / len(rows) if rows else 0.0

    summary = {
        "samples": len(rows),
        "groups": sorted(groups),
        "track_top1": rate("track_top", 1),
        "track_top5": rate("track_top", 5),
        "image_top1": rate("image_top", 1),
        "image_top5": rate("image_top", 5),
        "fused_top1": rate("fused_top", 1),
        "fused_top5": rate("fused_top", 5),
        "track_available": sum(1 for r in rows if not r["track_only"]) / len(rows),
        "image_available": sum(1 for r in rows if not r["image_only"]) / len(rows),
        "track_ms_p50": statistics.median([r["track_ms"] for r in rows]),
        "track_ms_p95": float(np.percentile([r["track_ms"] for r in rows], 95)),
        "image_ms_p50": statistics.median([r["image_ms"] for r in rows]),
        "image_ms_p95": float(np.percentile([r["image_ms"] for r in rows], 95)),
        "low_share": sum(1 for r in rows if r["fused_share"] < 0.80) / len(rows),
        "rows": rows,
    }
    print(json.dumps({k: v for k, v in summary.items() if k != "rows"}, ensure_ascii=False, indent=2))
    if args.out:
        with open(args.out, "w", encoding="utf-8") as f:
            json.dump(summary, f, ensure_ascii=False, indent=2)
        print("wrote", args.out)


if __name__ == "__main__":
    main()
