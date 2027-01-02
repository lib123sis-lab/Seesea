# SPDX-License-Identifier: LGPL-2.1-or-later
"""Local POT evaluation of InkConsensus branches, not end-to-end IME accuracy.

Use locally licensed archives. Nothing is downloaded. Strokes stay in memory.
Only aggregate counts are printed. Requires javac, java, numpy and onnxruntime.
"""
import argparse
import json
from pathlib import Path
import random
import struct
import subprocess
import tempfile

import numpy as np
import onnxruntime as rt

from casia_pot import samples, writers

MAIN = Path(__file__).resolve().parents[2] / "app/src/main"
PACKAGE = "org.fcitx.fcitx5.android.input.handwriting.offline"
ASSETS = MAIN / "assets/handwriting/youmo"
BRIDGE = """
package %s;
import java.io.*;
import java.util.*;

public class PlaneProbe {
    public static void main(String[] args) throws IOException {
        DataInputStream in = new DataInputStream(new BufferedInputStream(System.in));
        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(System.out));
        for (int n = in.readInt(); n > 0; n--) out.writeBoolean(Character.isIdeographic(in.readInt()));
        out.flush();
        for (int n; (n = in.readInt()) > 0;) {
            List<float[][]> strokes = new ArrayList<>(n);
            while (n-- > 0) {
                float[][] stroke = new float[in.readInt()][2];
                for (float[] p : stroke) { p[0] = in.readInt(); p[1] = in.readInt(); }
                strokes.add(stroke);
            }
            InkPlanes ink = new InkPlanes(strokes);
            float[] path = ink.path();
            out.writeInt(path.length);
            for (float x : path) out.writeFloat(x);
            for (float x : ink.image()) out.writeFloat(x);
            out.flush();
        }
    }
}
""" % PACKAGE


def infer(model, stream, shape, count):
    tensor = np.frombuffer(stream.read(count * 4), ">f4").astype("float32").reshape(shape)
    output, = model.run(None, {model.get_inputs()[0].name: tensor})
    return output.reshape(-1).astype("float64")


def evaluate(proc, models, prior, labels, mask, archive, args):
    counts = {name: {"top1": 0, "top5": 0} for name in ("path", "image", "fusion")}
    # Compare the pair shortcut against isolated glyphs with known labels.
    # Only count cases that would otherwise request a third recognizer.
    shortcut = {"eligible": 0, "skipped": 0, "skippedCorrect": 0}
    seen = set()
    for i, (writer, member) in enumerate(writers(archive, args.start + args.writers)):
        if i < args.start:
            continue
        if writer in seen:
            raise ValueError("Repeated writer")
        seen.add(writer)
        for gold, strokes in random.Random(1000 + writer).sample(list(samples(member)), args.per_writer):
            proc.stdin.write(struct.pack(">i", len(strokes)))
            for stroke in strokes:
                proc.stdin.write(struct.pack(">i" + "ii" * len(stroke), len(stroke),
                                             *(value for point in stroke for value in point)))
            proc.stdin.flush()
            size, = struct.unpack(">i", proc.stdout.read(4))
            path = infer(models[0], proc.stdout, (1, -1, 7), size)
            image = infer(models[1], proc.stdout, (1, 9, 64, 64), 9 * 64 * 64)
            fusion = .7 * image + .3 * path + .2 * prior
            for name, score in zip(counts, (path, image, fusion)):
                if not np.isfinite(score).all():
                    raise ValueError("Non-finite score")
                top = np.argsort(-np.where(mask, score, -np.inf), kind="stable")[:5]
                counts[name]["top1"] += gold == labels[top[0]]
                counts[name]["top5"] += any(gold == labels[j] for j in top)
            # The visible shortlist is Han-only. The independent votes and
            # margin must still compete against the entire model alphabet.
            han = np.partition(np.where(mask, fusion, -np.inf), -2)[-2:]
            if han[1] - han[0] <= 4:
                shortcut["eligible"] += 1
                leader = int(fusion.argmax())
                if mask[leader] and path.argmax() == image.argmax() == leader:
                    second = np.partition(fusion, -2)[-2]
                    if fusion[leader] - second >= 2:
                        shortcut["skipped"] += 1
                        shortcut["skippedCorrect"] += gold == labels[leader]
    return {"samples": len(seen) * args.per_writer, "writers": len(seen),
            **counts, "pairVerificationOnIsolatedGlyphs": shortcut}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("archives", type=Path, nargs="+")
    parser.add_argument("--start", type=int, default=40)
    parser.add_argument("--writers", type=int, default=20)
    parser.add_argument("--per-writer", type=int, default=60)
    args = parser.parse_args()
    if args.start < 0 or min(args.writers, args.per_writer) <= 0:
        parser.error("Invalid sampling range")
    prior = np.fromfile(ASSETS / "prior.data", "<f4").astype("float64")
    labels = (ASSETS / "chars.txt").read_text(encoding="utf8")[:len(prior)]
    options = rt.SessionOptions()
    options.inter_op_num_threads = options.intra_op_num_threads = 1
    options.add_session_config_entry("session.intra_op.allow_spinning", "0")
    models = [rt.InferenceSession(str(ASSETS / f"char_{branch}.ort"), sess_options=options,
                                  providers=["CPUExecutionProvider"]) for branch in ("path", "image")]
    with tempfile.TemporaryDirectory() as work:
        source = Path(work) / "PlaneProbe.java"
        source.write_text(BRIDGE, encoding="utf8")
        planes = MAIN / "java" / PACKAGE.replace(".", "/") / "InkPlanes.java"
        subprocess.run(["javac", "-encoding", "UTF-8", "-d", work, source, planes], check=True)
        with subprocess.Popen(["java", "-Xmx48m", "-cp", work, PACKAGE + ".PlaneProbe"],
                              stdin=subprocess.PIPE, stdout=subprocess.PIPE) as proc:
            proc.stdin.write(struct.pack(">i" + "i" * len(labels), len(labels), *map(ord, labels)))
            proc.stdin.flush()
            mask = np.frombuffer(proc.stdout.read(len(labels)), "?")
            for i, archive in enumerate(args.archives):
                result = evaluate(proc, models, prior, labels, mask, archive, args)
                print(json.dumps({"archiveIndex": i, "runtime": rt.__version__, **result}), flush=True)
            proc.stdin.write(struct.pack(">i", 0))
            proc.stdin.flush()
            if proc.wait() != 0:
                raise RuntimeError("Feature extraction failed")


if __name__ == "__main__":
    main()
