#!/usr/bin/env python3
"""Build the supplemental native Wusong dictionary from the project's released v3 archive."""

import argparse
import hashlib
import json
from pathlib import Path
import shutil
import subprocess
import tempfile
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / "app/src/main/assets"
ARCHIVE_SHA256 = "3c64e59f108e1c8ed36b737246294eab787ea55230d477521037756591941733"
WUSONG_SHA256 = "d476164735d1b9ac82bccf91b289202c9c1be0c0d7ce49730fe2f182f1d35e5b"
WUSONG_ENTRIES = 876_022


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def decode(path):
    entries = {}
    with path.open(encoding="utf-8") as stream:
        for line in stream:
            line = line.strip()
            if not line:
                continue
            word, reading, score = line.rsplit(maxsplit=2)
            key = (word, reading)
            score = float(score)
            if key not in entries or score > entries[key]:
                entries[key] = score
    return entries


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("archive", type=Path, help="Pinned project release rime-ice-v3.zip")
    parser.add_argument("output", type=Path, help="Path for the verified bundled-wusong.dict")
    parser.add_argument("--converter", default="libime_pinyindict")
    args = parser.parse_args()
    if digest(args.archive) != ARCHIVE_SHA256:
        parser.error("The archive does not match the pinned Wusong v3 release")

    base = ASSETS / "usr/share/libime/sc.dict"
    previous = ASSETS / "usr/share/fcitx5/pinyin/dictionaries/modern-cn.dict"
    args.output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="penguin-wusong-") as directory:
        staging = Path(directory)
        with ZipFile(args.archive) as release:
            wusong = Path(release.extract("modern-cn.dict", staging))
        if digest(wusong) != WUSONG_SHA256:
            raise ValueError("The Wusong v3 dictionary digest differs")

        def decode_native(dictionary):
            text = staging / (dictionary.stem + "-staging.txt")
            subprocess.run([args.converter, "-d", dictionary, text], check=True)
            return decode(text)

        core_entries = decode_native(base)
        release_entries = decode_native(wusong)
        if len(release_entries) != WUSONG_ENTRIES:
            raise ValueError("The Wusong v3 release entry count differs")
        previous_entries = decode_native(previous)
        additions = {
            key: score for key, score in release_entries.items() if key not in core_entries
        }
        preserved = {
            key: score for key, score in previous_entries.items()
            if key not in release_entries and key not in core_entries
        }
        additions.update(preserved)
        text = staging / "bundled-wusong.txt"
        with text.open("w", encoding="utf-8", newline="\n") as stream:
            for (word, reading), score in sorted(additions.items(), key=lambda item: item[0]):
                stream.write(f"{word} {reading} {score!r}\n")
        binary = staging / "bundled-wusong.dict"
        subprocess.run([args.converter, text, binary], check=True)
        roundtrip = decode_native(binary)
        if roundtrip != additions:
            raise ValueError("Native encode/decode changed the supplemental dictionary")
        if core_entries.keys() & roundtrip.keys() or release_entries.keys() - (core_entries.keys() | roundtrip.keys()):
            raise ValueError("Core and supplemental coverage check failed")
        shutil.copyfile(binary, args.output)

    print(json.dumps({
        "releaseEntries": len(release_entries),
        "coreEntries": len(core_entries),
        "duplicatesWithCore": len(release_entries.keys() & core_entries.keys()),
        "previousOnlyPreserved": len(preserved),
        "supplementalEntries": len(roundtrip),
        "supplementalBytes": args.output.stat().st_size,
        "sha256": digest(args.output),
        "releaseSha256": ARCHIVE_SHA256,
        "coreSha256": digest(base),
        "previousSha256": digest(previous),
    }, indent=2))


if __name__ == "__main__":
    main()
