# SPDX-License-Identifier: LGPL-2.1-or-later
"""Compare the original and shared Qwen3-ASR decoders on the local CPU.

Use Python 3.12, numpy 2.3.5, onnx 1.18.0 and onnxruntime 1.22.0.
Run on two extracted decoder files. Synthetic inputs contain no recorded speech.
Cold measurements use fresh processes and sessions, with OS file caches left
intact. They do not measure Android AssetManager or microphone startup latency.
"""

import argparse
import hashlib
import json
import multiprocessing
import statistics
import time
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path

import numpy as np
import onnxruntime as ort

from share_asr_embedding import AFTER, BEFORE, EMBED, OUTPUT

CASES = ((1, 0), (8, 2), (32, 8))
VOCAB = 151936
WIDTH = 1024


def options(threads):
    opt = ort.SessionOptions()
    opt.intra_op_num_threads = threads
    opt.inter_op_num_threads = 1
    opt.enable_cpu_mem_arena = False
    opt.enable_mem_pattern = False
    return opt


def check_lookups(original, shared):
    """Execute the candidate's actual replacement nodes on every vocabulary ID."""
    import onnx
    from onnx import helper, numpy_helper

    source = onnx.load(original)
    values, = [numpy_helper.to_array(t) for t in source.graph.initializer if t.name == EMBED + "_quantized"]
    del source
    model = onnx.load(shared)
    nodes = [op for op in model.graph.node if op.name.startswith("shared/")]
    required = {x for op in nodes for x in op.input}
    feed = {}
    inputs = [helper.make_tensor_value_info("input_ids", onnx.TensorProto.INT64, [1, "seq"])]
    for t in model.graph.initializer:
        if t.name in required:
            inputs.append(helper.make_tensor_value_info(t.name, t.data_type, list(t.dims)))
            feed[t.name] = numpy_helper.to_array(t)
    output = helper.make_tensor_value_info(OUTPUT, onnx.TensorProto.UINT8, [1, "seq", WIDTH])
    micro = helper.make_model(helper.make_graph(nodes, "lookup", inputs, [output]),
                              ir_version=model.ir_version, opset_imports=model.opset_import)
    del model, nodes
    session = ort.InferenceSession(micro.SerializeToString(), options(1), providers=["CPUExecutionProvider"])
    digest = hashlib.sha256()
    for start in range(0, VOCAB, 1024):
        stop = min(start + 1024, VOCAB)
        feed["input_ids"] = np.arange(start, stop, dtype=np.int64)[None, :]
        actual, = session.run(None, feed)
        if not np.array_equal(actual[0], values[start:stop]):
            raise ValueError(f"Changed embedding between token {start} and {stop - 1}")
        digest.update(actual)
    return {"values": VOCAB * WIDTH, "sha256": digest.hexdigest()}


def sample(session, tokens, audio):
    rng = np.random.default_rng(67 + tokens)
    ids = rng.integers(128, 151600, size=(1, tokens), dtype=np.int64)
    ids[0, :audio] = 151676  # The pinned decoder's audio token.
    # Even a text-only decode step gathers a dummy frame before masking it.
    feed = {
        "input_ids": ids,
        "audio_features": rng.standard_normal((1, max(1, audio), WIDTH), dtype=np.float32),
        "attention_mask": np.ones((1, tokens), np.int64),
        "cache_position": np.arange(tokens, dtype=np.int64),
    }
    empty = np.zeros((1, 512, 8, 128), np.float32)
    for tensor in session.get_inputs():
        if tensor.name.startswith(("cache_key_", "cache_value_")):
            feed[tensor.name] = empty
    return feed


def run_once(session, feed):
    start = time.perf_counter_ns()
    outputs = session.run(None, feed)
    elapsed = (time.perf_counter_ns() - start) / 1e6
    if len(outputs) != 57:
        raise ValueError("Expected logits and 28 key/value pairs")
    digest = hashlib.sha256()
    for tensor in outputs:
        if not np.isfinite(tensor).all():
            raise ValueError("Non-finite decoder output")
        digest.update(tensor)
    return elapsed, digest.hexdigest()


def measure(path, threads, repeats):
    start = time.perf_counter_ns()
    session = ort.InferenceSession(str(path), options(threads), providers=["CPUExecutionProvider"])
    load = (time.perf_counter_ns() - start) / 1e6
    feeds = {n: sample(session, n, audio) for n, audio in CASES}
    first, cold_digest = run_once(session, feeds[32])
    hashes, warm = {}, {}
    for n, feed in feeds.items():
        _, hashes[n] = run_once(session, feed)
        if n == 32 and hashes[n] != cold_digest:
            raise ValueError("Cold and warm outputs differ")
        warm[n] = []
        for _ in range(repeats):
            elapsed, digest = run_once(session, feed)
            if digest != hashes[n]:
                raise ValueError(f"Output changed during repeated {n}-token inference")
            warm[n].append(elapsed)
    return {"session_ms": load, "first_32_ms": first, "warm_ms": warm, "sha256": hashes}


def isolated(fn, *args):
    with ProcessPoolExecutor(1, mp_context=multiprocessing.get_context("spawn")) as pool:
        return pool.submit(fn, *args).result()


def medians(rows):
    def median(values):
        return round(statistics.median(values), 3)

    return {
        "session_ms": median(r["session_ms"] for r in rows),
        "first_32_ms": median(r["first_32_ms"] for r in rows),
        "warm_ms": {n: median(statistics.median(r["warm_ms"][n]) for r in rows) for n, _ in CASES},
    }


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("original", type=Path)
    cli.add_argument("shared", type=Path)
    cli.add_argument("--threads", type=int, default=3)
    cli.add_argument("--rounds", type=int, default=2, help="Alternate which model runs first")
    cli.add_argument("--repeats", type=int, default=8, help="Warm runs per input length per session")
    args = cli.parse_args()
    if min(args.threads, args.rounds, args.repeats) <= 0:
        cli.error("threads, rounds and repeats must be positive")
    paths = {"original": args.original, "shared": args.shared}
    for name, pin in (("original", BEFORE), ("shared", AFTER)):
        with paths[name].open("rb") as f:
            if hashlib.file_digest(f, "sha256").hexdigest() != pin:
                raise ValueError(f"Unexpected {name} decoder")
    lookup = isolated(check_lookups, args.original, args.shared)
    rows = {name: [] for name in paths}
    reference = None
    for seq in range(args.rounds):
        for name in (reversed(paths) if seq % 2 else paths):
            report = isolated(measure, paths[name], args.threads, args.repeats)
            if reference is not None and report["sha256"] != reference:
                raise ValueError(f"Logits or cache outputs differ in {name} round {seq + 1}")
            reference = report["sha256"]
            rows[name].append(report)
    print(json.dumps({
        "ort_cpu": ort.__version__, "threads": args.threads, "lookups": lookup,
        "medians": {name: medians(records) for name, records in rows.items()}, "runs": rows,
    }, indent=2))


if __name__ == "__main__":
    main()
