"""Verify the five optional binary packs and join their readings without enabling them.

Usage: python3 optional_training.py VERIFIED_DOWNLOAD_DIR NEW_OUTPUT_DIR
Requires libime_pinyindict. Outputs stay outside the APK. Preserve upstream attribution.
"""
import collections
import hashlib
import json
from pathlib import Path
import re
import shutil
import sqlite3
import subprocess
import sys
import tempfile
import unicodedata

from unified_training import ROOT, ASSETS, records

def catalog(downloads):
    root = ASSETS / "dictionaries"
    for row in json.loads((root / "downloads/manifest.json").read_text())["resources"]:
        yield row, downloads / row["filename"]
    for row in json.loads((root / "game-packs/manifest.json").read_text())["packs"]:
        yield row, ROOT / "data/lexicon/games/distribution" / (row["id"] + ".dict")

def key(word, spelling):
    word = unicodedata.normalize("NFC", word.strip())
    spelling = re.sub("[ ’']+", "'", spelling.lower().strip().replace("ü", "v"))
    if not word or not re.fullmatch("[a-z]+(?:'[a-z]+)*", spelling):
        return None
    return word, spelling

def build(downloads, out, tmp):
    db = sqlite3.connect(tmp / "words.db")
    db.execute("PRAGMA cache_size=-64000")
    db.execute("CREATE TABLE reading(word TEXT, pinyin TEXT, source TEXT, weight TEXT)")
    write = "INSERT INTO reading VALUES(?,?,?,?)"
    for name, word, spelling in records():
        pair = key(word, spelling)
        if pair:
            db.execute(write, (*pair, name, None))
    report = {}
    for row, binary in catalog(downloads):
        name = row["id"]
        if name in report or binary.stat().st_size != row["bytes"]:
            raise ValueError(name)
        with binary.open("rb") as f:
            if hashlib.file_digest(f, "sha256").hexdigest() != row["sha256"]:
                raise ValueError("digest " + name)
        dump = tmp / "dump.txt"
        subprocess.run(["libime_pinyindict", "-d", binary, dump], check=True)
        counts = collections.Counter()
        with dump.open(encoding="utf8") as f:
            for line in f:
                word, spelling, score = line.rstrip().rsplit(" ", 2)
                counts["rows"] += 1
                pair = key(word, spelling)
                if not pair:
                    counts["unparsed"] += 1
                    continue
                if not re.fullmatch("[一-鿿]+", word) or len(word) != spelling.count("'")+1:
                    counts["outside_simple_han"] += 1
                db.execute(write, (*pair, "optional/" + name, score))
        if not counts["rows"] or counts["rows"] != row.get("entries", row.get("entryCount")):
            raise ValueError((name, counts))
        report[name] = dict(row, **counts)
        print(name, counts, flush=True)
    db.execute("CREATE INDEX by_reading ON reading(word,pinyin,source)")
    db.execute("CREATE VIEW unified AS SELECT word,pinyin,count(*) AS occurrences FROM reading GROUP BY word,pinyin")
    total, unique = db.execute("SELECT sum(occurrences),count(*) FROM unified").fetchone()
    report["summary"] = dict(total=total, unique=unique, duplicate_rows=total-unique)
    db.commit()
    db.close()
    out.mkdir(parents=True, exist_ok=False)
    shutil.copyfile(tmp / "words.db", out / "words.db")
    (out / "sources.json").write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf8")
    print(report["summary"])

if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as tmp:
        build(Path(sys.argv[1]), Path(sys.argv[2]), Path(tmp))
