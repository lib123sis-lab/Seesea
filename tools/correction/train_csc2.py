#!/usr/bin/env python3
"""Train the second-generation character-level CSC tagger (Chinese spelling correction).

Data is synthesised from the wiki corpus with the very confusion tables the app
ships (`assets/corrector/same_pinyin.tsv`, `same_stroke.tsv`): every training
sentence is corrupted at ~3% of its characters, and the model learns to map the
corrupted character back to the original one.

The model is a 2-layer BiGRU with a 4000-char output head; only corrupted
positions contribute to the loss. Export is a plain ONNX graph with full-position
logits so the app can correct a whole segment in one forward pass.

Usage:
    python tools/correction/train_csc.py [--steps 3000] [--out build/csc]
"""
from __future__ import annotations

import argparse
import json
import math
import random
import time
from collections import Counter
from pathlib import Path

import numpy as np
import torch
import torch.nn as nn

ROOT = Path(__file__).resolve().parents[2]
CORRECTOR = ROOT / "app/src/main/assets/corrector"
DEFAULT_CORPUS = ROOT.parent / "corpus/zhwiki.jsonl"

SEQ = 64
CORRUPT_WEIGHT = 5.0
CONF_THRESHOLD = 0.8
TOP_K_CHARS = 6000
CORRUPT_RATE = 0.04
PINYIN_SHARE = 0.75


def load_confusions(path: Path) -> dict[str, list[str]]:
    table: dict[str, set[str]] = {}
    if not path.is_file():
        return {}
    for line in path.read_text(encoding="utf-8").splitlines():
        parts = line.split("\t")
        if len(parts) != 2:
            continue
        a, b = parts[0].strip(), parts[1].strip()
        if len(a) != 1 or len(b) != 1:
            continue
        table.setdefault(a, set()).add(b)
        table.setdefault(b, set()).add(a)
    return {k: sorted(v) for k, v in table.items() if v}


def is_cjk(ch: str) -> bool:
    return "\u4e00" <= ch <= "\u9fff"


def read_corpus(path: Path, max_chars: int) -> list[str]:
    text: list[str] = []
    total = 0
    with path.open(encoding="utf-8") as fh:
        for line in fh:
            try:
                body = json.loads(line).get("completion", "")
            except json.JSONDecodeError:
                continue
            cleaned = "".join(ch for ch in body if is_cjk(ch))
            if len(cleaned) < SEQ:
                continue
            text.append(cleaned)
            total += len(cleaned)
            if total >= max_chars:
                break
    return text


def windows(lines: list[str], stride: int = SEQ // 2) -> list[str]:
    out: list[str] = []
    for line in lines:
        for start in range(0, len(line) - SEQ + 1, stride):
            out.append(line[start:start + SEQ])
    return out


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


def corrupt_batch(batch: list[str], table: dict[str, list[str]], vocab: dict[str, int],
                  rng: random.Random, pinyin: dict[str, list[str]] | None = None) -> tuple[torch.Tensor, torch.Tensor, torch.Tensor]:
    ids = torch.zeros((len(batch), SEQ), dtype=torch.long)
    target = torch.full((len(batch), SEQ), -100, dtype=torch.long)
    mask = torch.zeros((len(batch), SEQ), dtype=torch.float32)
    for row, clean in enumerate(batch):
        chars = list(clean)
        for i, ch in enumerate(chars):
            want = vocab.get(ch, 1)
            target[row, i] = want
            ids[row, i] = want
            mask[row, i] = 1.0
        # Corrupt a few characters *after* the target is fixed: correcting is the
        # supervised signal, keeping clean text unchanged is the other half.
        for i, ch in enumerate(chars):
            pool = table.get(ch)
            if pool and rng.random() < CORRUPT_RATE:
                # Real typos are dominated by homophones; sampling pinyin
                # confusions more often than shape confusions narrows the gap
                # between synthetic and real errors.
                py = (pinyin or {}).get(ch)
                if py and rng.random() < PINYIN_SHARE:
                    repl = rng.choice(py)
                else:
                    repl = rng.choice(pool)
                if repl != ch:
                    chars[i] = repl
                    ids[row, i] = vocab.get(chars[i], 1)
                    mask[row, i] = CORRUPT_WEIGHT
    return ids, target, mask


@torch.no_grad()
def evaluate(model: CscModel, samples: list[str], table: dict[str, list[str]],
             vocab: dict[str, int], index: list[str], rng: random.Random,
             pinyin: dict[str, list[str]] | None = None) -> dict[str, float]:
    model.eval()
    total_err = corrected = clean_chars = false_changes = 0
    detect_tp = detect_fp = 0
    for start in range(0, len(samples), 64):
        batch = samples[start:start + 64]
        ids, target, _ = corrupt_batch(batch, table, vocab, rng, pinyin)
        logits = model(ids)
        probs = logits.softmax(dim=-1)
        conf, pred = probs.max(dim=-1)
        changed = (pred != ids) & (conf >= CONF_THRESHOLD) & (pred > 1)
        for row, clean in enumerate(batch):
            for i, ch in enumerate(clean):
                total_err += 1
                is_corrupt = ids[row, i].item() != target[row, i].item()
                want = target[row, i].item()
                got = pred[row, i].item()
                if is_corrupt:
                    if got == want:
                        corrected += 1
                    if changed[row, i]:
                        detect_tp += 1
                else:
                    clean_chars += 1
                    if changed[row, i]:
                        false_changes += 1
                        detect_fp += 1
    model.train()
    return {
        "corrupted": total_err - clean_chars,
        "corrected": corrected,
        "recovery": corrected / max(1, total_err - clean_chars),
        "clean_chars": clean_chars,
        "false_changes": false_changes,
        "false_rate": false_changes / max(1, clean_chars),
        "detect_precision": detect_tp / max(1, detect_tp + detect_fp),
    }


@torch.no_grad()
def sweep_metrics(model: CscModel, samples: list[str], table: dict[str, list[str]],
                  vocab: dict[str, int], pinyin: dict[str, list[str]]) -> dict[str, str]:
    """Recovery / false-change trade-off at several confidence thresholds."""
    model.eval()
    rng = random.Random(20261201)
    out: dict[str, str] = {}
    for th in (0.5, 0.6, 0.7, 0.8, 0.9, 0.95):
        corrected = corrupted = clean_chars = false_changes = 0
        for start in range(0, len(samples), 64):
            batch = samples[start:start + 64]
            ids, target, _ = corrupt_batch(batch, table, vocab, rng, pinyin)
            probs = model(ids).softmax(dim=-1)
            conf, pred = probs.max(dim=-1)
            changed = (pred != ids) & (conf >= th) & (pred > 1)
            is_corrupt = ids != target
            corrected += int(((pred == target) & changed & is_corrupt).sum())
            corrupted += int(is_corrupt.sum())
            clean_chars += int((~is_corrupt).sum())
            false_changes += int((changed & ~is_corrupt).sum())
        out[f"conf{th}"] = f"{corrected / max(1, corrupted):.3f}/{false_changes / max(1, clean_chars) * 100:.2f}%/net{corrected - false_changes:+d}"
    model.train()
    return out



CHECKPOINT_EVERY = 500


def save_checkpoint(out: Path, model, args, index, metrics, params):
    out.mkdir(parents=True, exist_ok=True)
    torch.save({"state": model.state_dict(), "emb": args.emb, "hidden": args.hidden,
                "layers": args.layers, "seq": SEQ}, out / "csc.pt")
    (out / "csc-vocab.txt").write_text("\n".join(index), encoding="utf-8")
    payload = {"seq": SEQ, "vocab": len(index), "params": params}
    if metrics is not None:
        payload["metrics"] = metrics
    (out / "csc-meta.json").write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")

def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--corpus", default=str(DEFAULT_CORPUS))
    ap.add_argument("--max-chars", type=int, default=12_000_000)
    ap.add_argument("--steps", type=int, default=3000)
    ap.add_argument("--batch", type=int, default=128)
    ap.add_argument("--emb", type=int, default=128)
    ap.add_argument("--hidden", type=int, default=192)
    ap.add_argument("--layers", type=int, default=2)
    ap.add_argument("--lr", type=float, default=2e-3)
    ap.add_argument("--threads", type=int, default=10)
    ap.add_argument("--out", default=str(ROOT / "build/csc"))
    ap.add_argument("--smoke", action="store_true")
    args = ap.parse_args()

    torch.set_num_threads(args.threads)
    random.seed(20261129)
    np.random.seed(20261129)
    torch.manual_seed(20261129)

    pinyin = load_confusions(CORRECTOR / "same_pinyin.tsv")
    stroke = load_confusions(CORRECTOR / "same_stroke.tsv")
    table: dict[str, set[str]] = {}
    for src in (pinyin, stroke):
        for k, vs in src.items():
            table.setdefault(k, set()).update(vs)
    table = {k: sorted(v) for k, v in table.items()}
    print(f"confusion chars {len(table)}", flush=True)

    corpus = Path(args.corpus)
    lines = read_corpus(corpus, 6_000_000 if args.smoke else args.max_chars)
    print(f"corpus lines {len(lines)}", flush=True)
    counter: Counter = Counter()
    for line in lines:
        counter.update(line)
    chars = [ch for ch, _ in counter.most_common(TOP_K_CHARS)]
    vocab = {ch: idx + 2 for idx, ch in enumerate(chars)}  # 0 pad, 1 unk
    index = ["<pad>", "<unk>"] + chars
    covered = sum(1 for line in lines for ch in line if ch in vocab)
    total = sum(len(line) for line in lines)
    print(f"vocab {len(index)} coverage {covered / max(1, total):.4f}", flush=True)

    samples = windows(lines)
    random.shuffle(samples)
    held = samples[: max(64, len(samples) // 100)]
    train = samples[len(held):]
    print(f"windows train {len(train)} held {len(held)}", flush=True)

    model = CscModel(len(index), args.emb, args.hidden, args.layers, 0.15)
    params = sum(p.numel() for p in model.parameters())
    print(f"params {params / 1e6:.2f}M", flush=True)
    opt = torch.optim.Adam(model.parameters(), lr=args.lr)
    loss_fn = nn.CrossEntropyLoss(ignore_index=-100, reduction="none")
    rng = random.Random(7)

    steps = 40 if args.smoke else args.steps
    model.train()
    t0 = time.time()
    for step in range(1, steps + 1):
        batch = [train[rng.randrange(len(train))] for _ in range(args.batch)]
        ids, target, mask = corrupt_batch(batch, table, vocab, rng)
        logits = model(ids)
        raw = loss_fn(logits.reshape(-1, logits.size(-1)), target.reshape(-1)).reshape(target.shape)
        loss = (raw * mask).sum() / mask.sum().clamp(min=1.0)
        opt.zero_grad()
        loss.backward()
        nn.utils.clip_grad_norm_(model.parameters(), 1.0)
        opt.step()
        if step % 100 == 0 or step == steps:
            speed = step * args.batch / (time.time() - t0)
            print(f"step {step}/{steps} loss {loss.item():.4f} {speed:.0f} windows/s", flush=True)
        if step % CHECKPOINT_EVERY == 0:
            save_checkpoint(Path(args.out), model, args, index, None, params)

    # Save before the (memory-hungry) evaluation: a crash here must not lose the run.
    save_checkpoint(Path(args.out), model, args, index, None, params)
    metrics = evaluate(model, held, table, vocab, index, rng, pinyin)
    print("metrics " + json.dumps({k: round(v, 4) for k, v in metrics.items()}), flush=True)
    print(f"sweep {sweep_metrics(model, held, table, vocab, pinyin)}", flush=True)
    save_checkpoint(Path(args.out), model, args, index, metrics, params)
    print(f"saved to {args.out}", flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
