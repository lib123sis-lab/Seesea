#!/usr/bin/env python3
"""Generate nine-key abbreviation entries from bundled game-pack names.

The shipped t9 index is keyed by the initials of *whole* phrases (97767 = 战双帕弥什),
so a two-letter abbreviation such as 97 has no direct entry. For each bundled name we
emit the prefix abbreviations of its first 2..4 characters (97 -> 战双), which is what
an abbreviation user expects.
"""
import json
import sys
import unicodedata
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "app" / "src" / "main" / "assets"
PINYIN = ASSETS / "handwriting" / "pinyin.tsv"
MANIFEST = ASSETS / "dictionaries" / "game-packs" / "manifest.json"
OUT = ASSETS / "ninekey" / "t9-abbrev.tsv"

DIGITS = {
    "a": "2", "b": "2", "c": "2",
    "d": "3", "e": "3", "f": "3",
    "g": "4", "h": "4", "i": "4",
    "j": "5", "k": "5", "l": "5",
    "m": "6", "n": "6", "o": "6",
    "p": "7", "q": "7", "r": "7", "s": "7",
    "t": "8", "u": "8", "v": "8",
    "w": "9", "x": "9", "y": "9", "z": "9",
}

# Acceptance abbreviations: top word of the matching key in the shipped
# app/src/main/assets/usr/share/fcitx5/pinyin/t9-index.txt table. Kept deliberately
# small; the script exists so the list has a traceable source, not as a general lexicon.
CURATED = {
    "458": "海伦汀",
    "2259": "保持联系",
    "5259": "可不可以",
    "53543": "克尔凯郭尔",
    "539579": "孔夫子旧书网",
}


def strip_tones(pinyin: str) -> str:
    decomposed = unicodedata.normalize("NFD", pinyin.lower().replace("ü", "v"))
    return "".join(ch for ch in decomposed if not unicodedata.combining(ch))


def initial(pinyin: str) -> str:
    p = strip_tones(pinyin)
    if p.startswith("zh"):
        return "z"
    if p.startswith("ch"):
        return "c"
    if p.startswith("sh"):
        return "s"
    return p[:1]


def main() -> int:
    chars = {}
    for line in PINYIN.read_text(encoding="utf-8").splitlines():
        parts = line.split("\t")
        if len(parts) >= 2 and parts[0]:
            chars[parts[0]] = parts[1]
    manifest = json.loads(MANIFEST.read_text(encoding="utf-8"))
    names = [p.get("name", "") for p in manifest.get("packs", [])]
    names += [p.get("name", "") for p in manifest.get("previousPacks", [])]
    entries = {}
    for digits, word in CURATED.items():
        entries[(digits, word)] = None
    for name in names:
        if not name or len(name) < 2:
            continue
        for k in range(2, min(4, len(name)) + 1):
            prefix = name[:k]
            if any(ch not in chars for ch in prefix):
                continue
            digits = "".join(DIGITS.get(initial(chars[ch]), "") for ch in prefix)
            if len(digits) != k:
                continue
            entries.setdefault((digits, prefix), None)
    OUT.parent.mkdir(parents=True, exist_ok=True)
    with OUT.open("w", encoding="utf-8", newline="\n") as f:
        for (digits, prefix) in sorted(entries):
            f.write(f"{digits}\t{prefix}\n")
    print(f"wrote {len(entries)} entries to {OUT}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
