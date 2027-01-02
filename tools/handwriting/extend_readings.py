#!/usr/bin/env python3
# SPDX-License-Identifier: LGPL-2.1-or-later
"""Append supplementary Han readings using the pinned pypinyin wheel, without importing it."""
import argparse
import hashlib
import json
from pathlib import Path
import unicodedata
import zipfile

ASSETS = Path(__file__).resolve().parents[2] / "app/src/main/assets"
TABLE = ASSETS / "handwriting/pinyin.tsv"
NOTICE = ASSETS / "handwriting/SOURCES.txt"
WHEEL = "6b7d286e06e362ad8a099112e0b53ab0159fb9e6239940f50b27b2873eba24fa"


def helper_readings():
    data = (ASSETS / "usr/share/fcitx5/pinyinhelper/py_table.mb").read_bytes()
    result = {}
    at = 0
    while at < len(data):
        end = at + 1 + data[at]
        char = data[at + 1:end].decode("utf-8")
        at = end + 1 + 3 * data[end]
        result[char] = data[end + 1:at]
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("wheel", type=Path)
    parser.add_argument("--write", action="store_true")
    args = parser.parse_args()
    if hashlib.sha256(args.wheel.read_bytes()).hexdigest() != WHEEL:
        raise ValueError("Expected pypinyin-0.56.0-py2.py3-none-any.whl")
    with zipfile.ZipFile(args.wheel) as archive:
        readings = json.loads(archive.read("pypinyin/pinyin_dict.json"))
        license_text = archive.read("pypinyin-0.56.0.dist-info/licenses/LICENSE.txt").decode().strip()
    raw = TABLE.read_bytes()
    rows = raw.decode().splitlines()
    existing = dict(line.split("\t") for line in rows)
    if len(existing) != len(rows) or not raw.endswith(b"\n"):
        raise ValueError("Expected unique terminated TSV rows")
    additions = {chr(int(code)): value.split(",")[0] for code, value in readings.items()
                 if 0x20000 <= int(code) <= 0x323AF}
    helper = helper_readings()
    if helper["𠮷"] != helper["吉"] or len(helper["吉"]) != 3:
        raise ValueError("Expected same unique tone-coded reading for 吉 and 𠮷")
    additions["𠮷"] = existing["吉"]
    # Unicode canonical equivalents are used only for pronunciation, never for editor output.
    additions["兔"] = existing[unicodedata.normalize("NFC", "兔")]
    missing = sorted(additions.keys() - existing.keys())
    notice = NOTICE.read_text(encoding="utf-8")
    if args.write:
        if missing:
            with TABLE.open("ab") as stream:
                stream.write("".join(f"{c}\t{additions[c]}\n" for c in missing).encode())
        if license_text not in notice:
            with NOTICE.open("a", encoding="utf-8", newline="\n") as stream:
                stream.write("\nSupplementary pinyin.tsv readings: tools/handwriting/extend_readings.py.\n"
                             "pypinyin 0.56.0, https://pypi.org/project/pypinyin/0.56.0/, first listed\n"
                             "reading from pypinyin/pinyin_dict.json. Existing rows unchanged.\n"
                             f"Wheel SHA256: {WHEEL}\n"
                             "𠮷 uses the matching 吉 entry in the existing fcitx5 py_table.mb above.\n"
                             "兔 uses the reading of its Unicode canonical equivalent 兔.\n\n"
                             + license_text + "\n")
    elif missing or license_text not in notice:
        raise ValueError("Missing pronunciation rows or MIT attribution")
    print(f"Existing={len(rows)} additions={len(missing)} total={len(rows)+len(missing)}")


if __name__ == "__main__":
    main()
