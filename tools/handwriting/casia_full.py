# SPDX-License-Identifier: LGPL-2.1-or-later
"""CASIA-OLHWDB online character training. Keep samples out of the project."""
import argparse
import hashlib
import json
import struct
import subprocess
from pathlib import Path

import numpy as np

from casia_directional import export


def records(archive, classes):
    cmd = ["java", "-Xmx384m", "-cp", str(classes),
           "org.fcitx.fcitx5.android.input.handwriting.offline.PotFeatures", str(archive)]
    with subprocess.Popen(cmd, stdout=subprocess.PIPE) as proc:
        while header := proc.stdout.read(8):
            writer, count = struct.unpack("<ii", header)
            if not 0 < count <= 6000*649*4 or count % (4*649):
                raise ValueError("Feature pipe size")
            buf = proc.stdout.read(count)
            if len(buf) != count:
                raise EOFError("Incomplete feature record")
            raw = np.frombuffer(buf, dtype="<f4").reshape(-1, 649)
            yield writer, raw[:, 0].copy().view("<i4"), raw[:, 1:]
        if proc.wait():
            raise RuntimeError("Failed extracting " + archive.name)


def summarize(archive, classes, cache):
    digest = hashlib.sha256()
    with archive.open("rb") as stream:
        for block in iter(lambda: stream.read(2**20), b""):
            digest.update(block)
    key = digest.hexdigest()
    out = cache / (key + ".npz")
    if out.is_file():
        with np.load(out) as data:
            return [data[k] for k in ("ids", "labels", "counts", "sums", "gram")]
    sums = np.zeros((65536, 648), dtype=np.float32)
    counts = np.zeros(65536, dtype=np.int64)
    gram = np.zeros((648, 648), dtype=np.float64)
    ids = []
    for writer, y, x in records(archive, classes):
        ids.append(writer)
        # Use unique indices to accumulate repeated labels correctly.
        if np.unique(y).size == len(y):
            sums[y] += x
            counts[y] += 1
        else:
            np.add.at(sums, y, x)
            np.add.at(counts, y, 1)
        gram += x.T @ x
        if len(ids) % 40 == 0:
            print(archive.name, len(ids), int(counts.sum()), flush=True)
    labels = np.flatnonzero(counts)
    ids = np.asarray(ids)
    counts, sums = counts[labels], sums[labels]
    np.savez(out, ids=ids, labels=labels, counts=counts, sums=sums, gram=gram)
    return ids, labels, counts, sums, gram


def fit(parts):
    labels = np.unique(np.concatenate([p[1] for p in parts]))
    sums = np.zeros((len(labels), 648), dtype=np.float64)
    counts = np.zeros(len(labels), dtype=np.int64)
    gram = np.zeros((648, 648), dtype=np.float64)
    for _, codes, n, vectors, outer in parts:
        indices = np.searchsorted(labels, codes)
        counts[indices] += n
        sums[indices] += vectors
        gram += outer
    means = sums/counts[:, None]
    covariance = (gram - means.T @ sums)/counts.sum()
    eig, basis = np.linalg.eigh(covariance)
    projection = basis * np.maximum(eig + .00035, .00035)**(-.5)
    return np.array(list(map(chr, labels))), means.astype(np.float32), projection.astype(np.float32)


def evaluate(archive, classes, model_path, train_ids):
    # Evaluate the actual quantized asset in batches without keeping the corpus in RAM.
    with model_path.open("rb") as stream:
        magic, n, scale = struct.unpack(">IIf", stream.read(12))
        if magic != 0x53444931:
            raise ValueError("Invalid direction model")
        center = np.fromfile(stream, ">f4", 648).astype(np.float32)
        projection = np.fromfile(stream, ">f4", 648**2).reshape(648,648).T.astype(np.float32)
        labels = np.fromfile(stream, ">i4", n)
        weights = np.fromfile(stream, np.int8, 648*n).reshape(n, 648).T.astype(np.float32)
    writers = set()
    size = hit = five = 0
    for writer, y, x in records(archive, classes):
        if writer in train_ids or writer in writers:
            raise ValueError("Train/test overlap")
        writers.add(writer)
        size += len(y)
        for j in range(0, len(y), 512):
            scores = ((x[j:j+512]-center) @ projection) @ weights
            expected = y[j:j+512]
            hit += int((labels[scores.argmax(axis=1)] == expected).sum())
            idx = np.searchsorted(labels, expected)
            valid = idx < n
            idx = idx.clip(max=n-1)
            actual = scores[np.arange(len(expected)), idx]
            better = (scores > actual[:, None]).sum(axis=1)
            tied = (scores == actual[:, None]) & (labels < expected[:, None])
            five += int((valid & (labels[idx] == expected) & (better+tied.sum(axis=1) < 5)).sum())
    return [len(writers), size, hit, five]


if __name__ == "__main__":
    p = argparse.ArgumentParser()
    p.add_argument("archives", type=Path)
    p.add_argument("classes", type=Path)
    p.add_argument("work", type=Path)
    p.add_argument("--part", choices=["1.0","1.1","1.2"])
    args = p.parse_args()
    args.work.mkdir(exist_ok=True, parents=True)
    parts, report = [], {}
    for version in ([args.part] if args.part else ["1.0", "1.1", "1.2"]):
        part = summarize(args.archives/(version+"Train.zip"), args.classes, args.work)
        parts.append(part)
        report[version+"Train"] = [len(part[0]), int(part[2].sum()), len(part[1])]
        print(version, report[version+"Train"], flush=True)
    if not args.part:
        seen = set(np.concatenate([item[0] for item in parts]))
        model = fit(parts)
        destination = args.work/"assets"
        export(model, destination/"handwriting/directional.bin")
        report["classes"] = len(model[0])
        print("trained", report, flush=True)
        for version in ("1.0","1.1","1.2"):
            test = evaluate(args.archives/(version+"Test.zip"), args.classes,
                            destination/"handwriting/directional.bin", seen)
            print(version, test, flush=True)
            report[version+"Test"] = test
        (args.work/"report.json").write_text(json.dumps(report, indent=2), encoding="utf8")
