# SPDX-License-Identifier: LGPL-2.1-or-later
"""Serialize local, non-distributable evaluation ink for tests/handwriting/CommonReplay.java."""
import argparse
import struct
from pathlib import Path

from casia_pot import traces


def write_samples(folder, out, holdout):
    splits = ("check", "check2", "check_rare") if holdout else ("test", "extra", "rare")
    for split in splits:
        archive = folder / ("1.2Test.zip" if split.endswith("rare") else "1.1Test.zip")
        rows = (folder / f"verified-{split}.tsv").read_text("utf8").splitlines()
        out.write(struct.pack(">i", len(rows)))
        for (group, gold, ink), row in zip(traces(archive, split), rows, strict=True):
            fields = row.split("\t")
            if fields[:2] != [group, gold]:
                raise ValueError("Replay order mismatch")
            for value in (gold, fields[-1]):
                data = value.encode("utf8")
                out.write(struct.pack(">H", len(data)) + data)
            out.write(struct.pack(">i", len(ink)))
            for stroke in ink:
                out.write(struct.pack(">i", len(stroke)))
                out.write(b"".join(struct.pack(">ff", *point) for point in stroke))


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("folder", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--holdout", action="store_true")
    args = parser.parse_args()
    with args.output.open("xb") as stream:
        write_samples(args.folder, stream, args.holdout)
