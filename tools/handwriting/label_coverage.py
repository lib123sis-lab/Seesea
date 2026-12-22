#!/usr/bin/env python3
# SPDX-License-Identifier: LGPL-2.1-or-later
"""List bundled Han labels by recognition path. Presence does not measure accuracy."""
import argparse
import struct
from pathlib import Path

ASSETS = Path(__file__).resolve().parents[2] / "app/src/main/assets/handwriting"


def stroke_labels(data):
    marker, version, count = struct.unpack_from("<III", data)
    if marker ^ 0x0EF71821 != len(data) or version != 1 or not 0 < count <= 20000:
        raise ValueError("Invalid Zinnia header")
    offset = 12
    for _ in range(count):
        label, _bias = struct.unpack_from("<16sf", data, offset)
        offset += 20
        name, terminator, _ = label.partition(bytes(1))
        if not name or not terminator:
            raise ValueError("Invalid stroke label")
        yield name.decode("utf-8")
        while True:
            index, _weight = struct.unpack_from("<if", data, offset)
            offset += 8
            if index == -1:
                break
    if offset != len(data):
        raise ValueError("Trailing stroke data")


def han(labels):
    # Include supplementary ideographs, exclude the Yijing symbols block.
    return {c for c in labels if len(c) == 1 and
            (0x3400 <= ord(c) <= 0x4DBF or 0x4E00 <= ord(c) <= 0x9FFF or 0x20000 <= ord(c) <= 0x323AF)}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("glyphs", nargs="?", default="昱𠮷龘鑫淼垚焱喆珏玥彧堃燊赟祎晟尧烨芃翊煜麤靐鱻犇嫑槑囧囍爨邬翟郗郝仝亓阚缪隗濮甯邝谌闫")
    args = parser.parse_args()
    track = han(stroke_labels((ASSETS / "handwriting-zh_CN.model").read_bytes()))
    raster = han((ASSETS / "characters.txt").read_text(encoding="utf-8").splitlines())
    extra = set()
    model = ASSETS / "ink-centroids.bin"
    if model.exists():
        raw = model.read_bytes()
        magic, count = struct.unpack_from(">II", raw)
        if magic != 0x53494E31 or len(raw) != 8 + count * 264:
            raise ValueError("Invalid ink model")
        extra = han(chr(cp) for cp, in struct.iter_unpack(">I260x", raw[8:]))
    print(f"track={len(track)} raster={len(raster)} ink={len(extra)} union={len(track | raster | extra)}")
    for name, group in (("both", track & raster), ("track only", track - raster),
                        ("raster only", raster - track), ("ink only", extra - track - raster),
                        ("absent", set(args.glyphs) - track - raster - extra)):
        print(name, "".join(c for c in dict.fromkeys(args.glyphs) if c in group))


if __name__ == "__main__":
    main()
