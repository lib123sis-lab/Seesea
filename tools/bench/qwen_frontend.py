# SPDX-License-Identifier: LGPL-2.1-or-later
"""Compare Qwen3 ASR frontend storage on public test_wavs without modifying assets."""
import argparse
import gc
import json
import time
import wave
import unicodedata
from pathlib import Path

import numpy as np
import onnx
from onnx import helper, numpy_helper
import sherpa_onnx


def normalized(text):
    return "".join(c for c in unicodedata.normalize("NFKC", text).casefold() if c.isalnum())


def distance(a, b):
    row = list(range(len(b) + 1))
    for i, c in enumerate(a, 1):
        nxt = [i]
        for j, t in enumerate(b, 1):
            nxt.append(min(nxt[-1]+1, row[j]+1, row[j-1]+(c != t)))
        row = nxt
    return row[-1]


def report(source, result):
    lines = (source/"test_wavs"/"transcript.txt").read_text(encoding="utf-8-sig").splitlines()
    reference = {key: normalized(text) for key, text in (line.split(maxsplit=1) for line in lines if line.strip())}
    if set(reference) != set(result):
        raise ValueError("Expected exactly one reference per recording")
    errors = {key: distance(text, normalized(result[key])) for key, text in reference.items()}
    print("edit distance", sum(errors.values()), "reference chars", sum(map(len, reference.values())))
    print("per file", errors)


def shrink(source, target, mode):
    graph = onnx.load(source)
    ops = []
    for w in graph.graph.initializer:
        if w.data_type != onnx.TensorProto.FLOAT or len(w.raw_data) < 4096:
            continue
        array = numpy_helper.to_array(w)
        name = w.name
        if mode == "bf16":
            bits = array.view(np.uint32)
            if np.any(bits & 65535):
                raise ValueError("Cannot represent tensor exactly as BF16: " + name)
            high = (bits >> 16).astype("<u2")
            if not np.array_equal(high.astype(np.uint32) << 16, bits):
                raise ValueError("BF16 round-trip failed")
            w.CopyFrom(helper.make_tensor(name+".bf16", onnx.TensorProto.BFLOAT16,
                                          array.shape, high.tobytes(), raw=True))
            ops.append(helper.make_node("Cast", [w.name], [name], to=onnx.TensorProto.FLOAT))
        elif mode == "fp16":
            w.CopyFrom(numpy_helper.from_array(array.astype(np.float16), name+".half"))
            ops.append(helper.make_node("Cast", [w.name], [name], to=onnx.TensorProto.FLOAT))
        else:
            axis = 1 if array.ndim == 2 else 0
            reduce_axes = tuple(i for i in range(array.ndim) if i != axis)
            scale = np.maximum(np.max(abs(array), axis=reduce_axes, keepdims=True)/127, 1.e-10)
            data = np.rint(array/scale).clip(-127, 127).astype(np.int8)
            w.CopyFrom(numpy_helper.from_array(data, name+".int8"))
            graph.graph.initializer.extend([
                numpy_helper.from_array(scale.flatten(), name+".scale"),
                numpy_helper.from_array(np.zeros(scale.size, np.int8), name+".zero")])
            ops.append(helper.make_node("DequantizeLinear", [w.name, name+".scale", name+".zero"],
                                        [name], axis=axis))
    for op in reversed(ops):
        graph.graph.node.insert(0, op)
    onnx.checker.check_model(graph)
    onnx.save(graph, target)


def run(folder, front, threads):
    start = time.perf_counter()
    model = sherpa_onnx.OfflineRecognizer.from_qwen3_asr(
        conv_frontend=str(front), encoder=str(folder/"encoder.int8.onnx"),
        decoder=str(folder/"decoder.int8.onnx"), tokenizer=str(folder/"tokenizer"),
        num_threads=threads)
    print(front.name, front.stat().st_size, "load", round(time.perf_counter()-start, 3), flush=True)
    results = {}
    for path in sorted((folder/"test_wavs").glob("*.wav")):
        with wave.open(str(path)) as f:
            assert f.getnchannels() == 1 and f.getsampwidth() == 2
            stream = model.create_stream()
            stream.accept_waveform(f.getframerate(), np.frombuffer(f.readframes(f.getnframes()), "<i2").astype(np.float32)/32768)
        model.decode_stream(stream)
        results[path.name] = stream.result.text
        print(path.name, len(stream.result.text), flush=True)
    if not results:
        raise ValueError("No test audio")
    return results


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("source", type=Path)
    parser.add_argument("work", type=Path)
    parser.add_argument("--threads", type=int, default=3)
    args = parser.parse_args()
    args.work.mkdir(exist_ok=True, parents=True)
    original = args.source/"conv_frontend.onnx"
    for mode in ("bf16", "fp16", "int8"):
        shrink(original, args.work/(mode+".onnx"), mode)
    for mode in ("original", "bf16", "fp16", "int8"):
        gc.collect()
        result = run(args.source, original if mode == "original" else args.work/(mode+".onnx"), args.threads)
        (args.work/(mode+".json")).write_text(json.dumps(result, ensure_ascii=False), encoding="utf8")
        report(args.source, result)
        if mode == "original":
            baseline = result
        else:
            print(mode, "changed", [k for k in result if baseline[k] != result[k]], flush=True)
