#!/usr/bin/env python3
"""C3 evaluation harness for the optional MacBERT4CSC corrector.

Reads the 200-case set in app/src/test/resources/corrector/csc_cases.jsonl, runs the ONNX int8
model with the same acceptance rules as the Android decoder (CscDecoder.kt), and prints a JSON
table with detection precision/recall/F1, correction accuracy, false-change rate, p50/p95 latency
and peak memory.

The script is intentionally dependency-light: only `onnxruntime` (plus numpy, which it ships
with). It never touches a device, so it can be run on CI for regression numbers.

Baseline / ablation:
  * `--baseline FILE` reads C1-only predictions and prints both rows. The file format is one JSON
    object per line: {"id": 0, "edits": [{"start": 1, "wrong": "门", "right": "们"}]}.
    Exporting that file from the app is a separate step (see docs/development-v058/C2-csc.md);
    without it only the "c1+c2" row is produced.
  * `--mode suggest` (default) mirrors the default feature behaviour; `--mode auto` adds the
    0.95 automatic-apply threshold; `--mode both` prints both rows.

Usage:
  python tools/corrector/eval_csc.py \
      --model work/csc-pack/download/model_int8.onnx \
      --vocab work/csc-pack/download/vocab.txt \
      --out work/csc-pack/eval-suggest.json
"""
from __future__ import annotations

import argparse
import json
import math
import os
import sys
import time

import numpy as np
import onnxruntime as ort

HAN_RANGES = ((0x4E00, 0x9FFF), (0x3400, 0x4DBF), (0xF900, 0xFAFF))
MIN_SUGGEST_SCORE = 0.90
AUTO_APPLY_SCORE = 0.95
MAX_ORIGINAL_PROBABILITY = 0.05
MAX_EDITS = 2
# Mirrors CscDecoder.BLOCKED_SWAPS on the Android side: pronoun gender flips are never spelling
# corrections, so they are rejected even with a high score.
BLOCKED_SWAPS = {("他", "她"), ("她", "他")}


def is_han(ch: str) -> bool:
    code = ord(ch)
    return any(low <= code <= high for low, high in HAN_RANGES)


def load_vocab(path: str) -> tuple[dict[str, int], list[str]]:
    tokens: list[str] = []
    with open(path, encoding="utf-8") as handle:
        for line in handle:
            tokens.append(line.rstrip("\r\n"))
    return {token: index for index, token in enumerate(tokens)}, tokens


def tokenize(text: str, vocab: dict[str, int]) -> list[int] | None:
    cls = vocab.get("[CLS]")
    sep = vocab.get("[SEP]")
    if cls is None or sep is None:
        return None
    ids = [cls]
    for ch in text:
        token = vocab.get(ch)
        if token is None:
            return None
        ids.append(token)
    ids.append(sep)
    return ids


def softmax(row: np.ndarray) -> np.ndarray:
    shifted = row - float(row.max())
    exp = np.exp(shifted)
    return exp / float(exp.sum())


def run_case(session: ort.InferenceSession, input_names: set[str], ids: list[int]) -> np.ndarray:
    values = np.asarray([ids], dtype=np.int64)
    feed = {"input_ids": values}
    if "attention_mask" in input_names:
        feed["attention_mask"] = np.ones_like(values)
    if "token_type_ids" in input_names:
        feed["token_type_ids"] = np.zeros_like(values)
    logits = session.run(None, feed)[0]
    return np.asarray(logits)[0]


def decode_edits(
    text: str,
    ids: list[int],
    logits: np.ndarray,
    tokens: list[str],
    min_score: float,
    max_original_probability: float,
    max_edits: int,
) -> list[dict]:
    if logits.shape[0] != len(ids):
        return []
    edits: list[dict] = []
    for index in range(1, len(ids) - 1):
        row = logits[index]
        best_id = int(row.argmax())
        original_id = ids[index]
        if best_id == original_id:
            continue
        predicted = tokens[best_id] if 0 <= best_id < len(tokens) else ""
        original = tokens[original_id] if 0 <= original_id < len(tokens) else ""
        # Non-Han positions (punctuation etc.) are skipped, mirroring CscDecoder: the punctuator
        # owns them and they must not cancel an otherwise valid Han suggestion.
        if len(predicted) != 1 or len(original) != 1:
            continue
        if not is_han(original) or not is_han(predicted):
            continue
        if (original, predicted) in BLOCKED_SWAPS:
            continue
        if index - 1 >= len(text) or text[index - 1] != original:
            return []
        probabilities = softmax(row)
        score = float(probabilities[best_id])
        original_probability = float(probabilities[original_id])
        if score < min_score or original_probability > max_original_probability:
            continue
        edits.append(
            {
                "start": index - 1,
                "wrong": original,
                "right": predicted,
                "score": score,
                "original_probability": original_probability,
            }
        )
        if len(edits) > max_edits:
            return []
    return edits


def score(cases: list[dict], predictions: list[list[dict]], chars: int) -> dict:
    gold_errors = 0
    tp = fp = fn = 0
    exact = 0
    corrected_cases = 0
    predicted_total = 0
    for case, edits in zip(cases, predictions):
        gold_by_start = {item["start"]: item for item in case["gold"]}
        predicted_by_start = {item["start"]: item for item in edits}
        gold_errors += len(gold_by_start)
        predicted_total += len(predicted_by_start)
        case_ok = True
        for start, gold in gold_by_start.items():
            if start in predicted_by_start:
                tp += 1
                if predicted_by_start[start]["right"] == gold["right"]:
                    exact += 1
                else:
                    case_ok = False
            else:
                fn += 1
                case_ok = False
        for start in predicted_by_start:
            if start in gold_by_start:
                continue
            fp += 1
            case_ok = False
        if case_ok and edits:
            corrected_cases += 1
    precision = tp / (tp + fp) if tp + fp else 0.0
    recall = tp / (tp + fn) if tp + fn else 0.0
    f1 = 2 * precision * recall / (precision + recall) if precision + recall else 0.0
    non_gold = max(chars - gold_errors, 1)
    return {
        "cases": len(cases),
        "gold_errors": gold_errors,
        "predicted_edits": predicted_total,
        "detection": {
            "tp": tp,
            "fp": fp,
            "fn": fn,
            "precision": round(precision, 4),
            "recall": round(recall, 4),
            "f1": round(f1, 4),
        },
        "correction_accuracy": round(exact / gold_errors, 4) if gold_errors else 0.0,
        "corrected_cases": corrected_cases,
        "false_change_rate": round(fp / non_gold, 6),
    }


def percentile(values: list[float], fraction: float) -> float:
    if not values:
        return 0.0
    ordered = sorted(values)
    position = min(len(ordered) - 1, max(0, int(round(fraction * (len(ordered) - 1)))))
    return ordered[position]


def peak_memory_mb() -> float | None:
    try:
        import resource  # POSIX only
    except Exception:
        return None
    usage = resource.getrusage(resource.RUSAGE_SELF).ru_maxrss
    if sys.platform == "darwin":
        return round(usage / (1024 * 1024), 1)
    return round(usage / 1024, 1)


def evaluate(
    mode: str,
    cases: list[dict],
    session: ort.InferenceSession,
    input_names: set[str],
    tokens: list[str],
    vocab: dict[str, int],
    args: argparse.Namespace,
) -> dict:
    min_score = args.min_score
    if mode == "auto":
        min_score = max(min_score, args.auto_score)
    predictions: list[list[dict]] = []
    latencies: list[float] = []
    chars = 0
    skipped = 0
    for case in cases[: args.limit] if args.limit else cases:
        text = case["text"]
        chars += len(text)
        ids = tokenize(text, vocab)
        if ids is None:
            predictions.append([])
            skipped += 1
            continue
        started = time.perf_counter()
        logits = run_case(session, input_names, ids)
        latencies.append((time.perf_counter() - started) * 1000.0)
        predictions.append(
            decode_edits(
                text,
                ids,
                logits,
                tokens,
                min_score=min_score,
                max_original_probability=args.max_original_probability,
                max_edits=args.max_edits,
            )
        )
    used = cases[: args.limit] if args.limit else cases
    summary = score(used, predictions, chars)
    summary.update(
        {
            "mode": mode,
            "min_score": min_score,
            "max_original_probability": args.max_original_probability,
            "skipped_oov": skipped,
            "latency_ms": {
                "p50": round(percentile(latencies, 0.50), 2),
                "p95": round(percentile(latencies, 0.95), 2),
                "mean": round(sum(latencies) / len(latencies), 2) if latencies else 0.0,
            },
        }
    )
    return {"summary": summary, "predictions": predictions}


def as_row(name: str, summary: dict) -> dict:
    return {
        "engine": name,
        "detection_precision": summary["detection"]["precision"],
        "detection_recall": summary["detection"]["recall"],
        "detection_f1": summary["detection"]["f1"],
        "correction_accuracy": summary["correction_accuracy"],
        "false_change_rate": summary["false_change_rate"],
        "p50_ms": summary["latency_ms"]["p50"],
        "p95_ms": summary["latency_ms"]["p95"],
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    here = os.path.dirname(os.path.abspath(__file__))
    parser.add_argument("--model", default=os.path.join(here, "..", "..", "work", "csc-pack", "download", "model_int8.onnx"))
    parser.add_argument("--vocab", default=os.path.join(here, "..", "..", "work", "csc-pack", "download", "vocab.txt"))
    parser.add_argument(
        "--cases",
        default=os.path.join(here, "..", "..", "app", "src", "test", "resources", "corrector", "csc_cases.jsonl"),
    )
    parser.add_argument("--baseline", help="JSONL with C1-only predictions: {id, edits:[{start,wrong,right}]}")
    parser.add_argument("--mode", choices=["suggest", "auto", "both"], default="suggest")
    parser.add_argument("--min-score", type=float, default=MIN_SUGGEST_SCORE)
    parser.add_argument("--auto-score", type=float, default=AUTO_APPLY_SCORE)
    parser.add_argument("--max-original-probability", type=float, default=MAX_ORIGINAL_PROBABILITY)
    parser.add_argument("--max-edits", type=int, default=MAX_EDITS)
    parser.add_argument("--limit", type=int, default=0)
    parser.add_argument("--out", help="write the JSON table to this path")
    args = parser.parse_args()

    with open(args.cases, encoding="utf-8") as handle:
        cases = [json.loads(line) for line in handle if line.strip()]

    vocab, tokens = load_vocab(args.vocab)
    started = time.perf_counter()
    session = ort.InferenceSession(args.model, providers=["CPUExecutionProvider"])
    load_ms = (time.perf_counter() - started) * 1000.0
    input_names = {item.name for item in session.get_inputs()}

    modes = ["suggest", "auto"] if args.mode == "both" else [args.mode]
    result: dict = {
        "model": os.path.basename(args.model),
        "load_ms": round(load_ms, 1),
        "peak_memory_mb": peak_memory_mb(),
        "table": [],
    }
    for mode in modes:
        evaluated = evaluate(mode, cases, session, input_names, tokens, vocab, args)
        result["table"].append(as_row("c1+c2:" + mode, evaluated["summary"]))
        result["detail:" + mode] = evaluated["summary"]
        result["predictions:" + mode] = evaluated["predictions"]

    if args.baseline:
        baseline: dict[int, list[dict]] = {}
        with open(args.baseline, encoding="utf-8") as handle:
            for line in handle:
                if not line.strip():
                    continue
                item = json.loads(line)
                baseline[item["id"]] = item.get("edits", [])
        predictions = [[{**edit} for edit in baseline.get(case["id"], [])] for case in cases]
        chars = sum(len(case["text"]) for case in cases)
        summary = score(cases, predictions, chars)
        summary["latency_ms"] = {"p50": 0.0, "p95": 0.0, "mean": 0.0}
        result["table"].append(as_row("c1", summary))

    table = result["table"]
    print(json.dumps(result, ensure_ascii=False, indent=2) if not args.out else json.dumps(result, ensure_ascii=False))
    if args.out:
        with open(args.out, "w", encoding="utf-8") as handle:
            json.dump(result, handle, ensure_ascii=False, indent=2)
        print(f"wrote {args.out}")
    print("\nengine | P | R | F1 | correction | false-change | p50 ms | p95 ms")
    for row in table:
        print(
            f"{row['engine']} | {row['detection_precision']:.3f} | {row['detection_recall']:.3f} | "
            f"{row['detection_f1']:.3f} | {row['correction_accuracy']:.3f} | {row['false_change_rate']:.4f} | "
            f"{row['p50_ms']:.1f} | {row['p95_ms']:.1f}"
        )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
