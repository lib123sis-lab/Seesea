# SPDX-License-Identifier: LGPL-2.1-or-later
"""CASIA-HWDB GNT -> quantized raster classifier in InkCentroids format."""
import argparse
import json
from pathlib import Path
import struct
import zipfile

import numpy as np
from PIL import Image


def samples(raw):
    i = 0
    while i < len(raw):
        size, tag, w, h = struct.unpack_from('<I2sHH', raw, i)
        # HWDB1.2 test writer 767 ends in 135 empty ten-byte records.
        if size == 10 and w == h == 0:
            i += size
            continue
        if size != 10+w*h or i+size > len(raw) or w*h == 0:
            raise ValueError('Invalid bitmap length')
        ch = tag.decode('gbk', 'replace')
        if len(ch) == 1 and '\u4e00' <= ch <= '\u9fff':
            image = Image.frombytes('L', (w,h), raw[i+10:i+size])
            yield ord(ch), image.resize((16,16), Image.Resampling.BOX).tobytes()
        i += size


def writers(archive):
    with zipfile.ZipFile(archive) as z:
        for item in z.infolist():
            if item.is_dir():
                continue
            writer = int(Path(item.filename).stem.split('-')[0])
            glyphs, images = zip(*samples(z.read(item)))
            x = np.frombuffer(b''.join(images), np.uint8).reshape(-1,256)
            x = np.maximum(248.0 - x.astype(np.float32), 0)
            x = np.sqrt(x / np.maximum(x.sum(axis=1, keepdims=True), 1))
            yield writer, np.asarray(glyphs), x


def train(files, report):
    sums = np.zeros((65536,256), np.float64)
    counts = np.zeros(65536, np.int64)
    gram = np.zeros((256,256), np.float64)
    seen = set()
    for path in files:
        before = int(counts.sum())
        for writer, y, x in writers(path):
            if writer in seen:
                raise ValueError(('duplicate writer', writer))
            seen.add(writer)
            np.add.at(sums, y, x)
            np.add.at(counts, y, 1)
            gram += x.T @ x
        report[path.name] = int(counts.sum()) - before
        print(path.name, report[path.name], flush=True)
    labels = np.flatnonzero(counts)
    means = sums[labels]/counts[labels, None]
    center = means.mean(axis=0)
    covariance = (gram - means.T @ sums[labels])/counts.sum()
    eig, basis = np.linalg.eigh(covariance)
    projection = basis * np.maximum(eig+.00035, .00035)**(-.5)
    projected = (means-center) @ projection
    projected /= np.maximum(np.linalg.norm(projected, axis=1, keepdims=True), 1e-6)
    weights = projected @ projection.T
    weights = np.rint(weights * (127/np.abs(weights).max())).astype(np.int8)
    bias = (weights @ center).astype(np.float32)
    return seen, labels, weights, bias


def run(root, output):
    report = {}
    files = sorted(root.glob('Gnt1.[012]TrainPart*.zip'))
    if len(files) != 7:
        raise ValueError('Need seven HWDB training archives')
    seen, labels, weights, bias = train(files, report)
    report.update(classes=len(labels), writers=len(seen))
    output.mkdir(exist_ok=True, parents=True)
    with (output/'ink-raster.bin').open('wb') as f:
        f.write(struct.pack('>II', 0x53494e31, len(labels)))
        for ch, b, w in zip(labels, bias, weights):
            f.write(struct.pack('>If', ch, b))
            f.write(w.tobytes())
    classifier = weights.T.astype(np.float32)
    for version in ('1.0','1.1','1.2'):
        path = root/('Gnt'+version+'Test.zip')
        total = hit = 0
        for writer, y, x in writers(path):
            if writer in seen:
                raise ValueError(('writer overlap', writer))
            seen.add(writer)
            for start in range(0,len(y),512):
                scores = x[start:start+512] @ classifier - bias
                hit += int((labels[scores.argmax(axis=1)] == y[start:start+512]).sum())
            total += len(y)
        report[path.name] = [total, hit]
        print(path.name, total, hit, flush=True)
    (output/'raster.json').write_text(json.dumps(report, indent=2), encoding='utf8')


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('root', type=Path)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    run(args.root, args.output)
