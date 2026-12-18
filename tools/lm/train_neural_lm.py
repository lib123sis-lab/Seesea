#!/usr/bin/env python3
"""Train a small word-level GRU language model, export ONNX, quantize to int8.

Usage (from repo root):
    python tools/lm/train_neural_lm.py \
        --corpus work/corpus/zhwiki.jsonl \
        --out build/neural-lm

The script is intentionally dependency-light: torch + onnx + onnxruntime only.
Vocabulary is derived from the corpus itself (top N tokens after forward maximum
matching with the project dictionaries), so the exported model ships its own
`word-lm-vocab.txt` and does not depend on the bigram table ids.
"""

import argparse
import collections
import json
import math
import os
import random
import struct
import sys
import time

import torch
import torch.nn as nn

UNK = "<unk>"
BOS = "<s>"


def load_dict_words(repo_root: str):
    """Words used for forward maximum matching (same spirit as gen_t9_all.py)."""
    words = set()
    candidates = [
        "app/src/main/assets/usr/share/fcitx5/pinyin/t9-full.txt",
        "app/src/main/assets/usr/share/fcitx5/pinyin/t9-index.txt",
        "tools/t9_curated.tsv",
        "app/src/main/assets/ranking/common-phrases.tsv",
    ]
    for rel in candidates:
        path = os.path.join(repo_root, rel)
        if not os.path.exists(path):
            continue
        with open(path, "r", encoding="utf-8", errors="ignore") as handle:
            for line in handle:
                line = line.strip()
                if not line or line.startswith("#"):
                    continue
                if rel.endswith("t9-full.txt") or rel.endswith("t9-index.txt"):
                    # buckets look like "566426=今天" or "566426 今天"
                    body = line.split("=", 1)[-1]
                    for part in body.split(" "):
                        part = part.strip()
                        if part and not part.isdigit():
                            words.add(part)
                elif rel.endswith("t9_curated.tsv"):
                    cols = line.split("\t")
                    if len(cols) >= 2:
                        words.add(cols[0].strip())
                        words.add(cols[1].strip())
                else:
                    cols = line.split("\t")
                    if len(cols) >= 2:
                        words.add(cols[1].strip())
    words = {w for w in words if w and len(w) <= 8}
    return words


def iter_corpus(path: str, max_chars: int):
    """Yield text chunks from a jsonl/corpus file without loading everything."""
    total = 0
    if path.endswith(".jsonl"):
        with open(path, "r", encoding="utf-8", errors="ignore") as handle:
            for line in handle:
                if total >= max_chars:
                    break
                try:
                    obj = json.loads(line)
                    text = obj.get("text") or obj.get("content") or obj.get("completion") or ""
                except Exception:
                    text = line
                if not text:
                    continue
                total += len(text)
                yield text
    else:
        with open(path, "r", encoding="utf-8", errors="ignore") as handle:
            buf = []
            size = 0
            for line in handle:
                if total >= max_chars:
                    break
                buf.append(line)
                size += len(line)
                total += len(line)
                if size >= 1_000_000:
                    yield "".join(buf)
                    buf = []
                    size = 0
            if buf:
                yield "".join(buf)


def segment(text: str, dictionary: set, max_len: int = 8):
    """Forward maximum matching; falls back to single characters."""
    out = []
    i = 0
    n = len(text)
    while i < n:
        matched = None
        upper = min(max_len, n - i)
        for length in range(upper, 0, -1):
            piece = text[i:i + length]
            if length == 1 or piece in dictionary:
                matched = piece
                break
        if matched is None:
            matched = text[i]
        i += len(matched)
        if matched.strip():
            out.append(matched)
    return out


def build_tokens(args, repo_root: str):
    dictionary = load_dict_words(repo_root)
    print(f"dict words: {len(dictionary)}", flush=True)
    tokens = [BOS]
    chars = 0
    for chunk in iter_corpus(args.corpus, args.max_chars):
        chars += len(chunk)
        for piece in segment(chunk, dictionary):
            tokens.append(piece)
        if chars % 4_000_000 < 1_000_000:
            print(f"  segmented {chars/1e6:.1f}M chars, {len(tokens)/1e6:.2f}M tokens", flush=True)
    print(f"total: {chars/1e6:.1f}M chars, {len(tokens)/1e6:.2f}M tokens", flush=True)
    return tokens


def build_vocab(tokens, vocab_size: int):
    counter = collections.Counter(tokens)
    kept = [UNK] + [w for w, _ in counter.most_common(vocab_size - 1) if w != UNK]
    vocab = {w: i for i, w in enumerate(kept)}
    print(f"vocab: {len(vocab)} (unk rate {counter[UNK] if UNK in counter else 0})", flush=True)
    return kept, vocab


class WordGRU(nn.Module):
    def __init__(self, vocab_size: int, emb: int, hidden: int, layers: int, dropout: float, seq: int):
        super().__init__()
        self.seq = seq
        self.emb = nn.Embedding(vocab_size, emb, padding_idx=0)
        self.drop = nn.Dropout(dropout)
        self.gru = nn.GRU(emb, hidden, layers, batch_first=True, dropout=dropout if layers > 1 else 0.0)
        # Factorised output layer: project hidden -> emb, then dot with the
        # (tied) embedding matrix. Keeps the parameter count at vocab*emb
        # instead of vocab*hidden, which matters for the 20MB budget.
        self.proj = nn.Linear(hidden, emb, bias=False)
        self.hidden = hidden
        self.layers = layers

    def forward(self, ids, state=None):
        x = self.drop(self.emb(ids))
        out, h = self.gru(x, state)
        last = out[:, -1, :]
        logits = torch.matmul(self.proj(last), self.emb.weight.t())
        return logits, h


def batch_iter(ids, batch_size: int, seq: int, steps: int):
    # tokens: list[int]; sample random windows
    n = len(ids)
    if n < seq + 2:
        raise SystemExit("corpus too small")
    for _ in range(steps):
        xs = torch.empty((batch_size, seq), dtype=torch.long)
        ys = torch.empty((batch_size,), dtype=torch.long)
        for b in range(batch_size):
            start = random.randrange(0, n - seq - 1)
            xs[b] = torch.tensor(ids[start:start + seq], dtype=torch.long)
            ys[b] = ids[start + seq]
        yield xs, ys


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--corpus", default="../corpus/zhwiki.jsonl")
    parser.add_argument("--out", default="build/neural-lm")
    parser.add_argument("--max-chars", type=int, default=40_000_000)
    parser.add_argument("--vocab", type=int, default=32_000)
    parser.add_argument("--emb", type=int, default=128)
    parser.add_argument("--hidden", type=int, default=320)
    parser.add_argument("--layers", type=int, default=2)
    parser.add_argument("--seq", type=int, default=32)
    parser.add_argument("--batch", type=int, default=512)
    parser.add_argument("--steps", type=int, default=20_000)
    parser.add_argument("--lr", type=float, default=3e-4)
    parser.add_argument("--threads", type=int, default=8)
    parser.add_argument("--seed", type=int, default=20261129)
    args = parser.parse_args()

    random.seed(args.seed)
    torch.manual_seed(args.seed)
    torch.set_num_threads(args.threads)
    repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
    os.chdir(repo_root)
    os.makedirs(args.out, exist_ok=True)

    tokens = build_tokens(args, repo_root)
    kept, vocab = build_vocab(tokens, args.vocab)
    ids = [vocab.get(t, 0) for t in tokens]
    print(f"encoded ids: {len(ids)}", flush=True)

    model = WordGRU(len(kept), args.emb, args.hidden, args.layers, 0.1, args.seq)
    print(f"params: {sum(p.numel() for p in model.parameters())/1e6:.2f}M", flush=True)
    optimizer = torch.optim.Adam(model.parameters(), lr=args.lr)
    criterion = nn.CrossEntropyLoss()
    started = time.time()
    running = 0.0
    for step, (xs, ys) in enumerate(batch_iter(ids, args.batch, args.seq, args.steps), 1):
        optimizer.zero_grad()
        logits, _ = model(xs)
        loss = criterion(logits, ys)
        loss.backward()
        torch.nn.utils.clip_grad_norm_(model.parameters(), 1.0)
        optimizer.step()
        running += loss.item()
        if step % 200 == 0:
            avg = running / 200
            running = 0.0
            speed = step * args.batch / max(time.time() - started, 1e-6)
            print(f"step {step}/{args.steps} loss {avg:.4f} ppl {math.exp(min(avg, 20)):.1f} {speed:.0f} w/s", flush=True)

    torch.save(model.state_dict(), os.path.join(args.out, "word-lm.pt"))
    with open(os.path.join(args.out, "word-lm-vocab.txt"), "w", encoding="utf-8") as handle:
        handle.write("\n".join(kept))

    # Export: context window of `seq` ids -> next-word logits (single forward).
    class Export(nn.Module):
        def __init__(self, inner):
            super().__init__()
            self.inner = inner

        def forward(self, ids):
            logits, _ = self.inner(ids)
            return logits

    export = Export(model).eval()
    dummy = torch.randint(1, len(kept) - 1, (1, args.seq), dtype=torch.long)
    onnx_path = os.path.join(args.out, "word-lm.onnx")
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
    int8_path = os.path.join(args.out, "word-lm-int8.onnx")
    quantize_dynamic(onnx_path, int8_path, weight_type=QuantType.QInt8, per_channel=True)
    print("quantized", int8_path, os.path.getsize(int8_path), flush=True)

    meta = {
        "vocab": len(kept),
        "emb": args.emb,
        "hidden": args.hidden,
        "layers": args.layers,
        "seq": args.seq,
        "vocabFile": "word-lm-vocab.txt",
        "model": "word-lm-int8.onnx",
        "bytes": os.path.getsize(int8_path),
    }
    with open(os.path.join(args.out, "word-lm.meta.json"), "w", encoding="utf-8") as handle:
        json.dump(meta, handle, ensure_ascii=False, indent=2)
    print("done", meta, flush=True)


if __name__ == "__main__":
    main()
