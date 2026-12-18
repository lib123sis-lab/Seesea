"""Evaluate a trained character-level CSC checkpoint (recovery / false rate / threshold sweep)."""

import argparse
import tempfile
import json
import random
import sys
from collections import Counter
from pathlib import Path

import numpy as np
import torch

sys.path.insert(0, str(Path(__file__).resolve().parent))
import train_csc2 as t  # noqa: E402


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--run", default=tempfile.gettempdir() + "/csc2b")
    ap.add_argument("--corpus", default=str(t.DEFAULT_CORPUS))
    ap.add_argument("--max-chars", type=int, default=40_000_000)
    ap.add_argument("--threads", type=int, default=10)
    args = ap.parse_args()

    torch.set_num_threads(args.threads)
    run = Path(args.run)
    payload = torch.load(run / "csc.pt", map_location="cpu")
    index = (run / "csc-vocab.txt").read_text(encoding="utf-8").split("\n")
    model = t.CscModel(len(index), payload["emb"], payload["hidden"], payload["layers"], 0.0)
    model.load_state_dict(payload["state"])
    model.eval()

    pinyin = t.load_confusions(t.CORRECTOR / "same_pinyin.tsv")
    stroke = t.load_confusions(t.CORRECTOR / "same_stroke.tsv")
    table = {}
    for src in (pinyin, stroke):
        for key, values in src.items():
            table.setdefault(key, set()).update(values)
    table = {key: sorted(value) for key, value in table.items()}

    lines = t.read_corpus(Path(args.corpus), args.max_chars)
    counter = Counter()
    for line in lines:
        counter.update(line)
    chars = [ch for ch, _ in counter.most_common(t.TOP_K_CHARS)]
    vocab = {ch: idx + 2 for idx, ch in enumerate(chars)}
    samples = t.windows(lines)
    held = samples[int(len(samples) * 0.99):]

    rng = random.Random(20261129)
    metrics = t.evaluate(model, held, table, vocab, index, rng, pinyin)
    print("metrics " + json.dumps({k: round(v, 4) for k, v in metrics.items()}), flush=True)
    print("sweep " + json.dumps(t.sweep_metrics(model, held, table, vocab, pinyin)), flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
