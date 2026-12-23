# SPDX-License-Identifier: LGPL-2.1-or-later
"""Compare the published Ismantic/Handwritten NCNN model with local FusionReplay results."""
import argparse
import hashlib
import json
import time
from pathlib import Path

import ncnn
import numpy as np
from PIL import Image

from casia_pot import traces
from fusion_replay import ink_bitmap

PINS = {
    "model.ncnn.param": "8c4d0e594d8a4644fb97411d2b6335f55fed2e1b37057bc88fced724295902a3",
    "model.ncnn.bin": "86a4802e3c8b2ddf1180f3de361546517d708674381e58b3d10b766dc8fba49e",
    "charset.json": "31f5700027c8692122cec5281d12c6382506b36d56075331cd73718f624d4ed2",
}


def prepare(strokes):
    image = ink_bitmap(strokes, .8)
    y, x = np.nonzero(np.asarray(image) < 220)
    box = image.crop((x.min(), y.min(), x.max() + 1, y.max() + 1))
    scale = 56 / max(box.size)
    w, h = (max(1, round(n * scale)) for n in box.size)
    canvas = np.zeros((1, 64, 64), dtype=np.float32)
    l, t = (64 - w) // 2, (64 - h) // 2
    canvas[0, t:t+h, l:l+w] = (255 - np.asarray(box.resize((w, h), Image.Resampling.BILINEAR))) / 255.
    return canvas


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("model", type=Path)
    parser.add_argument("data", type=Path)
    args = parser.parse_args()
    root = args.model
    for name, digest in PINS.items():
        if hashlib.sha256((root / name).read_bytes()).hexdigest() != digest:
            raise ValueError(name)
    ids = json.loads((root / "charset.json").read_text("utf8"))["char_to_idx"]
    chars = {v: k for k, v in ids.items()}
    net = ncnn.Net()
    net.opt.num_threads = 2
    net.opt.use_vulkan_compute = False
    if net.load_param(str(root / "model.ncnn.param")) or net.load_model(str(root / "model.ncnn.bin")):
        raise RuntimeError("NCNN load failed")
    print("split N covered base1 base5 ncnn1 ncnn5 ncnn10 hybrid1 hybrid5")
    latency = []
    for split in ("test", "extra", "rare"):
        data = args.data / ("1.2Test.zip" if split == "rare" else "1.1Test.zip")
        scores = []
        with (args.data / f"verified-{split}.tsv").open(encoding="utf8") as rows:
            for (group, gold, ink), row in zip(traces(data, split), rows, strict=True):
                fields = row.rstrip("\r\n").split("\t")
                if fields[:2] != [group, gold]:
                    raise ValueError("Replay order mismatch")
                base = fields[-1]
                x = prepare(ink)
                start = time.perf_counter()
                ex = net.create_extractor()
                if ex.input("in0", ncnn.Mat(x)):
                    raise ValueError("Invalid input")
                status, out = ex.extract("out0")
                logits = np.asarray(out).flatten()
                latency.append(1000 * (time.perf_counter() - start))
                if status or len(logits) != len(chars) or not np.isfinite(logits).all():
                    raise ValueError("Invalid scores")
                top = [chars[int(i)] for i in np.argsort(-logits)[:10]]
                # Only replace in-vocabulary slots. Every unsupported glyph retains its
                # position. Keep at least three of the existing top five where possible.
                mix = list(base)
                if mix and mix[0] in ids:
                    known = [ch for ch in mix if ch in ids]
                    order = iter(dict.fromkeys([top[0], known[0], top[1], *known]))
                    mix = [next(order) if ch in ids else ch for ch in mix]
                scores.append([1, gold in ids, base.startswith(gold), gold in base[:5],
                               gold == top[0], gold in top[:5], gold in top, gold in mix[:1], gold in mix[:5]])
        print(split, np.sum(scores, axis=0).tolist(), flush=True)
    print("ms p50 p95", np.percentile(latency[10:], [50, 95]))


if __name__ == "__main__":
    main()
