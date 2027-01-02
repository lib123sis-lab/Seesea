# SPDX-License-Identifier: LGPL-2.1-or-later
"""Derive compact glyph descriptors for offline handwriting re-ranking.

Use Python 3.12+, Pillow 13.0.0 (FreeType 2.14.3), NumPy 2.3.5.
Get the two Regular TTF files from the upstream release in SOURCE.
Use the existing LXGW WenKai asset only for absent characters.
No codepoints outside the installed stroke table are added.
"""
from __future__ import annotations

import argparse
import hashlib
import struct
from pathlib import Path

import numpy as np
from PIL import Image, ImageFont

SOURCE = "https://github.com/Fitzgerald-Porthmouth-Koenigsegg/Plangothic_Project/releases/tag/V2.9.5795"
HASHES = (
    "550b5d0775b15405946b18f4843df439a51e69508d7e6778d94c1f7a53dc5ad6",
    "681933370adfe0fc7253f77735275a82fea09fe4f8adba907bdeb46c110daf8f",
    "6cbc11b78b741b661930569c92d03e7926c29b66af7a10da1af355baa2acef9c",
)
ASSETS = Path(__file__).resolve().parents[2] / "app/src/main/assets"


def stroke_codes(path: Path, collisions: bool) -> set[int]:
    data = path.read_bytes()
    count, = struct.unpack_from(">I", data)
    ends = struct.unpack_from(f">{count}I", data, 4)
    base = 4 + 4 * count
    codes = set()
    for start, end in zip(ends, ends[1:] + (len(data) - base,)):
        labels = data[base + start:base + end].decode().split("\t")[1:]
        if collisions and len(labels) < 2:
            continue
        for label in labels:
            if len(label) == 1:
                cp = ord(label)
                if 0x3400 <= cp <= 0x9fff or 0x20000 <= cp <= 0x3347f:
                    codes.add(cp)
    return codes


def names(path: Path) -> list[str]:
    """Copy copyright, designer and licence information from OpenType names."""
    data = path.read_bytes()
    n, = struct.unpack_from(">H", data, 4)
    for i in range(n):
        tag, _, offset, size = struct.unpack_from(">4sIII", data, 12 + i * 16)
        if tag == b"name":
            break
    else:
        raise ValueError("missing name")
    table = data[offset:offset + size]
    _, count, storage = struct.unpack_from(">HHH", table)
    info = {}
    for i in range(count):
        platform, _, _, key, length, at = struct.unpack_from(">6H", table, 6 + 12 * i)
        if key in (0, 5, 8, 9, 13, 14) and platform in (0, 3):
            text = table[storage + at:storage + at + length].decode("utf-16-be")
            info[text] = None
    return list(info)


def describe(batch: list[Image.Image]) -> np.ndarray:
    # 9x9 regional ink mass, plus a 3x3 histogram of unsigned edge normals.
    # Square pooling makes the feature independent of screen pixel density.
    ink = np.stack(batch).astype(np.float32) / 255
    mass = ink.reshape(-1, 9, 5, 9, 5).mean((2, 4)).reshape(len(batch), -1)
    p = np.pad(ink, ((0, 0), (1, 1), (1, 1)))
    x = p[:, 1:-1, 2:] - p[:, 1:-1, :-2]
    y = p[:, 2:, 1:-1] - p[:, :-2, 1:-1]
    diagonal = np.minimum(abs(x), abs(y))
    edges = np.stack((abs(x) - diagonal, abs(y) - diagonal,
                      np.where(x*y >= 0, diagonal, 0),
                      np.where(x*y < 0, diagonal, 0)), axis=-1)
    hist = edges.reshape(-1, 3, 15, 3, 15, 4).sum((2, 4)).reshape(len(batch), -1)
    hist /= np.maximum(1, hist.max(1, keepdims=True))
    features = np.concatenate((mass, hist, np.zeros((len(batch), 1))), axis=1)
    values = np.rint(features * 15).astype(np.uint8)
    return (values[:, ::2] << 4) | values[:, 1::2]


def coverage(path: Path) -> set[int]:
    """Use the full-repertoire Unicode cmap, never substitute .notdef."""
    data = path.read_bytes()
    n, = struct.unpack_from(">H", data, 4)
    for index in range(n):
        tag, _, offset, size = struct.unpack_from(">4sIII", data, 12 + index * 16)
        if tag == b"cmap":
            break
    else:
        raise ValueError("Missing cmap")
    table = data[offset:offset + size]
    _, count = struct.unpack_from(">HH", table)
    for i in range(count):
        platform, encoding, at = struct.unpack_from(">HHI", table, 4 + 8 * i)
        fmt, = struct.unpack_from(">H", table, at)
        if fmt != 12 or (platform != 0 and (platform, encoding) != (3, 10)):
            continue
        groups, = struct.unpack_from(">I", table, at + 12)
        result = set()
        for j in range(groups):
            first, last, gid = struct.unpack_from(">III", table, at + 16 + 12 * j)
            result.update(range(first + int(gid == 0), last + 1))
        return result
    raise ValueError("Missing full-repertoire cmap")


def glyphs(path: Path, codes: set[int]) -> dict[int, bytes]:
    font = ImageFont.truetype(str(path), 96, layout_engine=ImageFont.Layout.BASIC)
    out = {}
    batch = {}

    def flush():
        if batch:
            for cp, data in zip(batch, describe(list(batch.values())), strict=True):
                out[cp] = data.tobytes()
            batch.clear()

    for cp in sorted(codes & coverage(path)):
        mask = font.getmask(chr(cp), mode="L")
        bounds = mask.getbbox()
        if not bounds:
            continue
        image = Image.frombytes("L", mask.size, bytes(mask)).crop(bounds)
        # Preserve elongation below 1:2 and above 2:1, allow natural handwriting slant.
        w, h = image.size
        extent = max(w, h) / 2
        size = tuple(max(1, round(45 * min(1, v / extent))) for v in (w, h))
        patch = Image.new("L", (45, 45))
        patch.paste(image.resize(size, Image.Resampling.BOX),
                    tuple((45 - v) // 2 for v in size))
        batch[cp] = patch
        if len(batch) == 128:
            flush()
    flush()
    return out


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("fonts", nargs=2, type=Path, help="P1 followed by P2")
    parser.add_argument("--collisions", action="store_true", help="only exact code ties")
    parser.add_argument("--stroke", type=Path, default=ASSETS / "keyboards/stroke.bin")
    parser.add_argument("--out", type=Path, default=ASSETS / "handwriting/rare-shape.bin")
    args = parser.parse_args()
    codes = stroke_codes(args.stroke, args.collisions)
    data = {}
    fonts = [*args.fonts, ASSETS / "fonts/LXGWWenKai-Regular.ttf"]
    for font, expected in zip(fonts, HASHES, strict=True):
        if hashlib.sha256(font.read_bytes()).hexdigest() != expected:
            raise ValueError(f"Unexpected font hash: {font}")
        print(*names(font), sep="\n")
        data.update(glyphs(font, codes - data.keys()))
        print(font.name, len(data), len(codes), flush=True)
    if not data or data.keys() != codes:
        raise ValueError("Incomplete glyph inventory")
    with args.out.open("wb") as out:
        out.write(struct.pack(">4sI", b"RGS1", len(data)))
        for cp, desc in sorted(data.items()):
            out.write(struct.pack(">I", cp))
            out.write(desc)
    print("SHA256", hashlib.sha256(args.out.read_bytes()).hexdigest())


if __name__ == "__main__":
    main()

