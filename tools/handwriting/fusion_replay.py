# SPDX-License-Identifier: LGPL-2.1-or-later
"""Replays single glyphs on the host. Pillow approximates Canvas. No session or context."""
import argparse
import gzip
import json
import random
import struct
import subprocess
import tarfile
from pathlib import Path

import numpy as np
import onnxruntime as ort
from PIL import Image, ImageDraw


def traces(archive, stress=False):
    with gzip.open("tests/handwriting/data/corpus-v045.json.gz", "rt", encoding="utf8") as f:
        samples = json.load(f)["samples"]
    for row in samples:
        if not stress and row["group"] in ("development", "heldout") and len(row["name"]) == 1:
            yield row["group"], row["name"], row["strokes"]
    glyphs = []
    with tarfile.open(archive) as t:
        for member in t:
            name = Path(member.name).stem
            if len(name) == 1 and 0x4e00 <= ord(name) <= 0x9fff:
                strokes = json.load(t.extractfile(member))["medians"]
                if len(strokes) >= 3:
                    glyphs.append((name, [[[x, 900-y] for x, y in s] for s in strokes]))
    random.Random(2341).shuffle(glyphs)
    if stress:
        # Disjoint from the 2,200 glyphs used for development and calibration.
        rng = random.Random(2312)
        for name, strokes in glyphs[2200:3200]:
            yield "standard", name, strokes
            mid = len(strokes) // 2
            order = strokes.copy()
            order[mid-1], order[mid] = order[mid], order[mid-1]
            yield "reordered", name, order
            joined = strokes[:mid-1] + [strokes[mid-1] + strokes[mid]] + strokes[mid+1:]
            tilt = rng.choice((-.15, .15))
            yield "connected", name, [[[x + tilt*y + rng.uniform(-8, 8), y + rng.uniform(-8, 8)]
                                       for x, y in s] for s in joined]
        return
    for i, (name, strokes) in enumerate(glyphs[:2200]):
        group = "dev" if i < 400 else "test" if i < 1200 else "validation"
        yield "median-" + group, name, strokes
        # One accidental pen connection plus a horizontal slant.
        join = len(strokes) // 2
        joined = strokes[:join-1] + [strokes[join-1] + strokes[join]] + strokes[join+1:]
        yield "joined-" + group, name, [[[x - .13*y, y] for x, y in s] for s in joined]


def ink_bitmap(strokes, scale):
    points = np.concatenate(strokes)
    low, high = points.min(axis=0), points.max(axis=0)
    im = Image.new("L", (192, 192), 255)
    pen = ImageDraw.Draw(im)
    for s in strokes:
        pos = ((np.asarray(s) - (low+high)*.5) * (scale*192/max(high-low)) + 96).round().astype(int)
        pen.line(list(map(tuple, pos)), fill=0, width=9, joint="curve")
        for x, y in (pos[0], pos[-1]):
            pen.ellipse((x-4, y-4, x+4, y+4), fill=0)
    return im


def raster(strokes, scale):
    im = ink_bitmap(strokes, scale)
    pixels = np.asarray(im.resize((48, 48), Image.Resampling.BILINEAR), dtype=np.float32)
    return np.tile(pixels / 127.5 - 1, (1, 3, 1, 1))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("archive", type=Path)
    parser.add_argument("classpath")
    parser.add_argument("output", type=Path)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--stress", action="store_true")
    mode.add_argument("--casia", choices=["train", "test", "extra", "rare", "check", "check2", "check_rare"])
    parser.add_argument("--directions", type=Path, help="Direction model file for the combined path")
    args = parser.parse_args()
    opts = ort.SessionOptions()
    opts.intra_op_num_threads = 2
    opts.inter_op_num_threads = 1
    opts.log_severity_level = 3
    model = ort.InferenceSession("app/src/main/assets/handwriting/rec.onnx", opts, providers=["CPUExecutionProvider"])
    main_class = "org.fcitx.fcitx5.android.input.handwriting.offline.FusionReplay"
    cmd = ["java", "-Dfile.encoding=UTF-8", "-cp", args.classpath, main_class]
    if args.directions:
        cmd.append(str(args.directions))
    if args.casia:
        from casia_pot import traces as casia_traces
        source = casia_traces(args.archive, args.casia)
    else:
        source = traces(args.archive, args.stress)
    totals = {}
    with subprocess.Popen(cmd, stdin=subprocess.PIPE, stdout=subprocess.PIPE) as proc, args.output.open("w", encoding="utf8") as out:
        for i, (group, gold, strokes) in enumerate(source):
            proc.stdin.write(struct.pack(">i", len(strokes)))
            for stroke in strokes:
                proc.stdin.write(struct.pack(">i", len(stroke)) + np.asarray(stroke, dtype=">f4").tobytes())
            for scale in (.8, .65):
                frames = model.run(None, {model.get_inputs()[0].name: raster(strokes, scale)})[0][0]
                proc.stdin.write(struct.pack(">i", len(frames)) + frames.astype("<f4").tobytes())
            proc.stdin.flush()
            result = proc.stdout.readline().decode("utf8").rstrip("\r\n")
            if not result:
                raise RuntimeError("Missing decoder output")
            print(group, gold, result, sep="\t", file=out)
            before, after = result.split("\t")[-2:]
            stats = totals.setdefault(group, [0] * 7)
            outcomes = (1, before.startswith(gold), after.startswith(gold), gold in before[:5],
                        gold in after[:5], after.startswith(gold) and not before.startswith(gold),
                        before.startswith(gold) and not after.startswith(gold))
            for index, value in enumerate(outcomes):
                stats[index] += value
            if i % 200 == 0:
                out.flush()
                print(i, flush=True)
        proc.stdin.write(struct.pack(">i", 0))
        proc.stdin.close()
        if proc.wait():
            raise RuntimeError("Replay failed")
    print("split samples old@1 new@1 old@5 new@5 recovered lost")
    for group, stats in totals.items():
        print(group, *stats)


if __name__ == "__main__":
    main()
