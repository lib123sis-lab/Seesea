# SPDX-License-Identifier: LGPL-2.1-or-later
"""Rebuild the optional QA decoder offline with Python 3.12, numpy 2.3.5,
onnx 1.18.0 and protobuf 5.29.5.

The input and output matrices describe the same token vectors with different
quantizers. Keep the output matrix intact. Recover the input lookup exactly
using a per-token fixed-point predictor and two bits of correction per value.
The rest of the graph, including its dequantizer and logits, stays untouched.

Generate with python -B tools/bench/share_asr_embedding.py /tmp/shared.onnx
and compare it to the original extracted decoder with verify_asr_embedding.py.
For the trial build only, pass -PseeseaQaAsrDecoder=/tmp/shared.onnx to Gradle.
Use tools/assets70/audit.py --apk <trial.apk> --qa-shared-asr to check the APK.
Omit both options for the original build and its standard asset audit.
"""

import argparse
import hashlib
import tempfile
import zipfile
from pathlib import Path

import numpy as np
import onnx
from onnx import helper, numpy_helper

SOURCE = Path(__file__).resolve().parents[2] / "app/src/main/assets/voice/model-qwen3-asr.zip"
BEFORE = "4f6885be5959ae26af3089d38ee7972c5fafbeeb1cf8d5e76eab6d8b61ca5771"
AFTER = "6d378c92da48cc264c6c523f6b616b0ae78d968113e2ea3499de45c00829c569"
EMBED = "thinker.model.embed_tokens.weight"
HEAD = "onnx::MatMul_9785"
OUTPUT = "/embed_tokens/Gather_output_0_quantized"


def packed_tables(weights):
    def array(name):
        return numpy_helper.to_array(weights[name])

    values = array(EMBED + "_quantized")
    head = array(HEAD + "_quantized")
    scale = array(EMBED + "_scale").item()
    zero = array(EMBED + "_zero_point").item()
    # Offset by 256 so signed integer division in the graph never rounds toward
    # zero across a negative numerator. Reserve one count for a negative error.
    multiplier = np.rint(array(HEAD + "_scale") / scale * 65536).astype("<i4")[:, None]
    head_zero = array(HEAD + "_zero_point").astype("<i4")[:, None]
    offset = (zero - 1 + 256) * 65536 + 32768 - head_zero * multiplier
    encoded = np.empty((len(values), 256), dtype=np.uint8)
    for start in range(0, len(values), 1024):
        rows = slice(start, start + 1024)
        base = (head[:, rows].T.astype("<i4") * multiplier[rows] + offset[rows]) // 65536
        errors = values[rows] - (base - 256)
        if base.min() < 0 or errors.min() < 0 or errors.max() > 2:
            raise ValueError("Input embeddings exceed the lossless prediction bounds")
        a, b, c, d = np.split(errors, 4, axis=1)
        encoded[rows] = a + 4 * b + 16 * c + 64 * d
        restored = np.concatenate([(encoded[rows] >> shift) & 3 for shift in (0, 2, 4, 6)], axis=1)
        if not np.array_equal(values[rows], base + restored - 256):
            raise ValueError("Embedding reconstruction failed")
    print(f"Verified {values.size:,} original bytes. Embedding SHA256 {hashlib.sha256(values).hexdigest()}")
    tables = {"res": encoded, "m": multiplier, "offset": offset}
    tables.update({str(n): np.array(n, dtype="<i4") for n in (4, 65536, 256)})
    return [numpy_helper.from_array(a, "packed." + k) for k, a in tables.items()]


def lookup_nodes():
    nodes = []

    def add(kind, inputs, output, **attributes):
        nodes.append(helper.make_node(kind, inputs, [output], name="shared/" + output, **attributes))

    # Gather only the selected tokens. No full-matrix transpose or materialization.
    add("Gather", [HEAD + "_quantized", "input_ids"], "packed.B", axis=1)
    add("Transpose", ["packed.B"], "packed.BT", perm=[1, 2, 0])
    add("Cast", ["packed.BT"], "packed.head", to=onnx.TensorProto.INT32)
    for key in ("m", "offset", "res"):
        add("Gather", ["packed." + key, "input_ids"], "packed." + key + "s", axis=0)
    add("Mul", ["packed.head", "packed.ms"], "packed.prod")
    add("Add", ["packed.prod", "packed.offsets"], "packed.sum")
    add("Div", ["packed.sum", "packed.65536"], "packed.approx")
    add("Cast", ["packed.ress"], "packed.x0", to=onnx.TensorProto.INT32)
    for j in range(3):
        add("Mod", [f"packed.x{j}", "packed.4"], f"packed.q{j}")
        add("Div", [f"packed.x{j}", "packed.4"], f"packed.x{j+1}")
    add("Concat", ["packed.q0", "packed.q1", "packed.q2", "packed.x3"], "packed.err", axis=2)
    add("Add", ["packed.approx", "packed.err"], "packed.exact256")
    add("Sub", ["packed.exact256", "packed.256"], "packed.exact")
    add("Cast", ["packed.exact"], OUTPUT, to=onnx.TensorProto.UINT8)
    return nodes


def replace(sequence, index, replacements):
    del sequence[index]
    for replacement in reversed(replacements):
        sequence.insert(index, replacement)


def convert(raw):
    if hashlib.sha256(raw).hexdigest() != BEFORE:
        raise ValueError("Expected the pinned, original Qwen3-ASR int8 decoder")
    model = onnx.load_model_from_string(raw)
    graph = model.graph
    tables = packed_tables({w.name: w for w in graph.initializer})
    index, = [i for i, w in enumerate(graph.initializer) if w.name == EMBED + "_quantized"]
    replace(graph.initializer, index, tables)
    index, = [i for i, op in enumerate(graph.node) if list(op.output) == [OUTPUT]]
    replace(graph.node, index, lookup_nodes())
    return model


def build(source, output):
    if output.exists():
        raise FileExistsError(f"Choose a new scratch output path: {output}")
    if source.suffix.lower() == ".zip":
        with zipfile.ZipFile(source) as archive:
            model = convert(archive.read("decoder.int8.onnx"))
    else:
        model = convert(source.read_bytes())
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output.parent) as folder:
        staged = Path(folder) / "decoder.onnx"
        onnx.save(model, staged)
        del model
        with staged.open("rb") as stream:
            checksum = hashlib.file_digest(stream, "sha256").hexdigest()
        if checksum != AFTER:
            raise ValueError(f"Unexpected decoder SHA256 {checksum}")
        onnx.checker.check_model(str(staged))
        staged.rename(output)
    print(f"{output}  {output.stat().st_size} bytes  SHA256 {checksum}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path, help="New .onnx file outside the project")
    parser.add_argument("--source", type=Path, default=SOURCE, help="Original model ZIP or extracted decoder")
    args = parser.parse_args()
    build(args.source, args.output)
