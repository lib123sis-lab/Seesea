"""Append missing handwriting readings to the single-syllable index without reshuffling words."""
import argparse
from pathlib import Path
import re
import unicodedata

ASSETS = Path(__file__).resolve().parents[2] / "app/src/main/assets"


def sync(write=False):
    table = ASSETS / "pinyin/syllable-chars.tsv"
    raw = table.read_text(encoding="utf-8").splitlines()
    index = {line.split("\t")[0]: n for n, line in enumerate(raw) if line and not line.startswith("#")}
    count = 0
    for line in (ASSETS / "handwriting/pinyin.tsv").read_text(encoding="utf-8").splitlines():
        char, _, reading = line.partition("\t")
        key = re.sub("[^a-z]", "", unicodedata.normalize("NFD", reading.lower()))
        if len(char) != 1 or not key:
            continue
        if key not in index:
            index[key] = len(raw)
            raw.append(key + "\t")
        if char not in raw[index[key]]:
            raw[index[key]] += char
            count += 1
    if count and write:
        table.write_bytes(("\n".join(raw) + "\n").encode())
    print(f"{count} missing readings, write={write}")
    return count


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--write", action="store_true")
    args = parser.parse_args()
    if sync(args.write) and not args.write:
        raise SystemExit(1)
