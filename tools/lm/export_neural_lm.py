#!/usr/bin/env python3
"""Re-export a trained word LM as an ONNX model that scores every position.

The training script's inline export returns only the last step; the runtime needs
all positions so it can score a whole candidate sentence with one forward pass.

Usage:
    python tools/lm/export_neural_lm.py --run build/neural-lm
"""

import argparse
import json
import os

import torch
import torch.nn as nn

from train_neural_lm import WordGRU


class ExportAllPositions(nn.Module):
    def __init__(self, inner: WordGRU):
        super().__init__()
        self.inner = inner

    def forward(self, ids):
        x = self.inner.drop(self.inner.emb(ids))
        out, _ = self.inner.gru(x, None)
        logits = torch.matmul(self.inner.proj(out), self.inner.emb.weight.t())
        return logits


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--run", default="build/neural-lm")
    parser.add_argument("--out", default="")
    parser.add_argument("--seq", type=int, default=0)
    args = parser.parse_args()

    run = args.run
    vocab_path = os.path.join(run, "word-lm-vocab.txt")
    state_path = os.path.join(run, "word-lm.pt")
    meta_path = os.path.join(run, "word-lm.meta.json")
    if not os.path.exists(state_path):
        raise SystemExit(f"missing {state_path}")

    vocab = open(vocab_path, encoding="utf-8").read().split("\n")
    meta = json.load(open(meta_path, encoding="utf-8")) if os.path.exists(meta_path) else {}
    seq = args.seq or int(meta.get("seq", 32))
    emb = int(meta.get("emb", 128))
    hidden = int(meta.get("hidden", 256))
    layers = int(meta.get("layers", 2))

    model = WordGRU(len(vocab), emb, hidden, layers, 0.1, seq)
    model.load_state_dict(torch.load(state_path, map_location="cpu"))
    model.eval()

    export = ExportAllPositions(model).eval()
    dummy = torch.randint(1, max(len(vocab) - 1, 2), (1, seq), dtype=torch.long)
    out_dir = args.out or run
    onnx_path = os.path.join(out_dir, "word-lm-all.onnx")
    try:
        torch.onnx.export(
            export, (dummy,), onnx_path,
            input_names=["input_ids"], output_names=["logits"],
            dynamic_axes={"input_ids": {0: "batch"}, "logits": {0: "batch"}},
            opset_version=17, dynamo=False,
        )
    except TypeError:
        torch.onnx.export(
            export, (dummy,), onnx_path,
            input_names=["input_ids"], output_names=["logits"],
            dynamic_axes={"input_ids": {0: "batch"}, "logits": {0: "batch"}},
            opset_version=17,
        )
    print("exported", onnx_path, flush=True)

    from onnxruntime.quantization import quantize_dynamic, QuantType
    int8_path = os.path.join(out_dir, "word-lm-all-int8.onnx")
    # Embedding Gather stays fp32 by design (dynamic quantization skips Gather);
    # that is the bulk of the file and keeps the model small enough for ~20MB.
    quantize_dynamic(onnx_path, int8_path, weight_type=QuantType.QInt8, per_channel=True)
    meta.update({
        "model": "word-lm-all-int8.onnx",
        "bytes": os.path.getsize(int8_path),
        "vocab": len(vocab),
        "seq": seq,
        "emb": emb,
        "hidden": hidden,
        "layers": layers,
    })
    with open(os.path.join(out_dir, "word-lm-all.meta.json"), "w", encoding="utf-8") as handle:
        json.dump(meta, handle, ensure_ascii=False, indent=2)
    print("done", meta, flush=True)


if __name__ == "__main__":
    main()
