# SPDX-License-Identifier: LGPL-2.1-or-later
"""Host-only raw ASR regression. Requires numpy and sherpa-onnx (tested with 2.0.4)."""
import argparse
import hashlib
from pathlib import Path
import wave

import numpy as np
import sherpa_onnx


APP = Path(__file__).resolve().parents[2] / "app"
FIXTURE = APP / "src/androidTest/assets/g113-unit.wav"
MODEL = APP / "build/generated/bundledVoice/assets/voice/bilingual"
EXPECTED = ("三点五公里", "零下十二度", "距离是三十五公里")


def audio():
    # Both distances spoken in the original fixture are decimal.
    original = read_pcm(FIXTURE, "baaa23821fddb796c92a2700c4e6dd08b54fffcc38c9b69a2b4f1b92680385e5")
    integer = read_pcm(FIXTURE.with_name("g113-integer.wav"),
                       "e3c38fb9d1eb9a8aa9c1c4343806e8da67ff78f9b1abbbe328e62733cb2ad60a")
    return np.concatenate((original, np.zeros(16000, dtype=np.float32), integer))


def read_pcm(path, expected):
    if hashlib.sha256(path.read_bytes()).hexdigest() != expected:
        raise ValueError("Synthetic fixture mismatch")
    with wave.open(str(path)) as wav:
        if wav.getparams()[:3] != (1, 2, 16000):
            raise ValueError("Expected mono PCM16 at 16 kHz")
        return np.frombuffer(wav.readframes(wav.getnframes()), "<i2").astype("float32") / 32768


def decode(rec, samples, pad, reset):
    stream = rec.create_stream()
    samples = np.pad(samples, (pad, 12000))
    for start in range(0, len(samples), 3200):
        stream.accept_waveform(16000, samples[start:start + 3200])
        while rec.is_ready(stream):
            rec.decode_stream(stream)
        if reset and rec.is_endpoint(stream):
            yield rec.get_result(stream)
            rec.reset(stream)
    stream.input_finished()
    while rec.is_ready(stream):
        rec.decode_stream(stream)
    yield rec.get_result(stream)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sweep", action="store_true", help="Compare padding and endpoint resets")
    args = parser.parse_args()
    samples = audio()
    rec = sherpa_onnx.OnlineRecognizer.from_transducer(
        str(MODEL / "tokens.txt"),
        *(str(MODEL / f"{part}.int8.onnx") for part in ("encoder", "decoder", "joiner")),
        enable_endpoint_detection=True, model_type="zipformer",
    )
    passed = True
    for pad in ((0, 1600, 4800, 8000) if args.sweep else (0,)):
        for reset in ((True, False) if args.sweep else (True,)):
            raw = "/".join(decode(rec, samples, pad, reset))
            remaining = raw
            missing = []
            for token in EXPECTED:
                _, found, tail = remaining.partition(token)
                if found:
                    remaining = tail
                else:
                    missing.append(token)
            print(f"pad={pad} reset={reset} missing={missing} raw={raw}")
            passed &= not missing
    return 0 if passed else 1


if __name__ == "__main__":
    raise SystemExit(main())
