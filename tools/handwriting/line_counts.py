# SPDX-License-Identifier: LGPL-2.1-or-later
"""Evaluate two to six Han characters in local WPTT files. Print counts only."""
import argparse
from pathlib import Path
import struct
import subprocess
import tempfile
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[2]
MODEL = ROOT / "app/src/main/java/org/fcitx/fcitx5/android/input/handwriting/offline/InkLineSegments.java"
PROBE = ROOT / "tests/handwriting/InkLineCount.java"


def samples(raw, *, include_label=False):
    cursor, = struct.unpack_from("<I", raw)
    if raw[4:8] != b"WPTT":
        raise ValueError("Expected WPTT page")

    def read(fmt):
        nonlocal cursor
        spec = struct.Struct("<" + fmt)
        result = spec.unpack_from(raw, cursor)
        cursor += spec.size
        return result

    length, _, count = read("III")
    if length != len(raw) - cursor + 12:
        raise ValueError("WPTT page size mismatch")
    strokes = []
    for _ in range(count):
        size, = read("H")
        points = raw[cursor:cursor + size * 4]
        strokes.append(list(struct.iter_unpack("<HH", points)))
        cursor += size * 4
    lines, = read("H")
    for _ in range(lines):
        size, = read("H")
        indices = read(f"{size}H")
        chars, = read("H")
        label = raw[cursor:cursor + chars * 2].decode("gb18030", errors="replace")
        cursor += chars * 2
        if include_label and len(label) == chars and 3 <= chars <= 7 and 4 <= size <= 96 and label[-1] in "。，、．":
            # Remove only an isolated terminal mark spatially separate from the last glyph.
            body = [pt for index in indices[:-1] for pt in strokes[index]]
            mark = strokes[indices[-1]]
            if body and mark:
                x, y = zip(*body)
                mx, my = zip(*mark)
                height = max(y) - min(y)
                if (min(mx) >= max(x) and min(my) >= min(y) + .52*height and
                        max(mx)-min(mx) < .34*height and max(my)-min(my) < .34*height):
                    label, indices, chars = label[:-1], indices[:-1], chars - 1
        if not (2 <= chars <= 6 and 3 <= size <= 96 and len(label) == chars):
            continue
        if all("一" <= ch <= "鿿" for ch in label):
            ink = [strokes[i] for i in indices]
            if all(ink):
                if include_label:
                    yield label, ink
                else:
                    yield chars, ink


def measure(folder, split):
    with tempfile.TemporaryDirectory() as classes:
        subprocess.run(["javac", "-encoding", "UTF-8", "-d", classes, MODEL, PROBE], check=True)
        command = ["java", "-cp", classes, "org.fcitx.fcitx5.android.input.handwriting.offline.InkLineCount"]
        with subprocess.Popen(command, stdin=subprocess.PIPE) as process:
            with process.stdin as stream:
                for version in ("2.0", "2.1", "2.2"):
                    with ZipFile(folder / f"{version}{split}.zip") as archive:
                        for item in archive.infolist():
                            if not item.filename.lower().endswith(".wptt"):
                                continue
                            for chars, strokes in samples(archive.read(item)):
                                stream.write(struct.pack(">ii", chars, len(strokes)))
                                for stroke in strokes:
                                    stream.write(struct.pack(">i", len(stroke)))
                                    for point in stroke:
                                        stream.write(struct.pack(">ii", *point))
                stream.write(struct.pack(">i", 0))
            if process.wait():
                raise RuntimeError("Ink segmentation check failed")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path)
    parser.add_argument("--split", choices=["Train", "Test"], default="Test")
    args = parser.parse_args()
    measure(args.folder, args.split)
