#!/usr/bin/env python3
"""Export the trained CSC tagger to int8 ONNX.

Input:  `csc.pt` + `csc-vocab.txt` produced by `train_csc.py`
Output: `csc-int8.onnx` (full-position logits, fixed 48 char window), `csc-vocab.txt`,
        `csc-meta.json`

Usage:
    python tools/correction/export_csc.py --run build/csc
"""
from __future__ import annotations

import argparse
import shutil
import json
from pathlib import Path

import torch
import torch.nn as nn


class CscModel(nn.Module):
    def __init__(self, vocab: int, emb: int, hidden: int, layers: int, dropout: float):
        super().__init__()
        self.embed = nn.Embedding(vocab, emb, padding_idx=0)
        self.drop = nn.Dropout(dropout)
        self.gru = nn.GRU(emb, hidden, layers, batch_first=True, bidirectional=True, dropout=dropout)
        self.head = nn.Linear(hidden * 2, vocab)

    def forward(self, ids: torch.Tensor) -> torch.Tensor:
        x = self.drop(self.embed(ids))
        out, _ = self.gru(x)
        return self.head(self.drop(out))


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--run", default="build/csc")
    ap.add_argument("--out", default="")
    args = ap.parse_args()

    run = Path(args.run)
    out = Path(args.out) if args.out else run
    out.mkdir(parents=True, exist_ok=True)
    payload = torch.load(run / "csc.pt", map_location="cpu")
    vocab = (run / "csc-vocab.txt").read_text(encoding="utf-8").split("\n")
    model = CscModel(len(vocab), payload["emb"], payload["hidden"], payload["layers"], 0.0)
    model.load_state_dict(payload["state"])
    model.eval()

    seq = int(payload["seq"])
    dummy = torch.zeros((1, seq), dtype=torch.long)
    onnx_path = out / "csc.onnx"
    torch.onnx.export(
        model, (dummy,), str(onnx_path),
        input_names=["input_ids"], output_names=["logits"],
        opset_version=17, dynamo=False,
    )
    print(f"exported {onnx_path} {onnx_path.stat().st_size} bytes")

    from onnxruntime.quantization import QuantType, quantize_dynamic
    int8_path = out / "csc-int8.onnx"
    quantize_dynamic(str(onnx_path), str(int8_path), weight_type=QuantType.QInt8)
    print(f"quantized {int8_path} {int8_path.stat().st_size} bytes")

    params = sum(p.numel() for p in model.parameters())
    meta = json.loads((run / "csc-meta.json").read_text(encoding="utf-8")) if (run / "csc-meta.json").is_file() else {}
    meta.update({
        "seq": seq,
        "vocab": len(vocab),
        "params": params,
        "onnx_bytes": int8_path.stat().st_size,
    })
    (out / "csc-meta.json").write_text(json.dumps(meta, ensure_ascii=False, indent=2), encoding="utf-8")
    shutil.copyfile(run / "csc-vocab.txt", out / "csc-vocab.txt")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
