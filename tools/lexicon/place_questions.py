# SPDX-License-Identifier: LGPL-2.1-or-later
"""Regenerate complete place readings from the consolidated offline master.

Use place_questions.py MASTER.sqlite place-questions.generated.tsv before
compiling a changed master. Only the combined readings.tsv ships in the APK.
"""
import argparse
from collections import defaultdict
import hashlib
from pathlib import Path
import re
import sqlite3

LANDMARKS = frozenset(
    "公园 大桥 大坝 水库 国家公园 自然保护区 景区 大峡谷 遗址 风景区 森林公园 风景名胜区 "
    "国家森林公园 湿地公园 大堤 故道 拦河坝 水电站".split()
)
ENDINGS = tuple(LANDMARKS) + ("寺", "庙")
LANDFORMS = frozenset("江河湖溪泉海湾港山岳峰岭谷峡林岩洞瀑沟塘滩岛屿坝潭崖坡川池")


def collect(db):
    sources = dict(db.execute("SELECT source,mask FROM origins"))
    required = sources["optional/zhwiki"] | sources["usr/share/fcitx5/pinyin/dictionaries/bundled-all.dict"]
    found = defaultdict(set)
    sql = "SELECT word,reading FROM entries WHERE sources & ? = ? AND length(word) BETWEEN 4 AND 11"
    for landmark, raw in db.execute(sql, (required, required)):
        if not landmark.endswith(ENDINGS):
            continue
        syllables = raw.split("'")
        if len(syllables) != len(landmark):
            continue
        for n in range(2, min(4, len(landmark) - 2) + 1):
            tail = landmark[n:]
            if landmark[n-1] not in LANDFORMS:
                continue
            if tail not in LANDMARKS and not (len(tail) <= 3 and tail.endswith(("寺", "庙"))):
                continue
            # The base name must exist separately, with precisely these syllables.
            base = landmark[:n]
            reading = "'".join(syllables[:n])
            if not re.fullmatch("[一-鿿]+", base) or not re.fullmatch("[a-z]+('[a-z]+)+", reading):
                continue
            row = db.execute("SELECT sources FROM entries WHERE word=? AND reading=?", (base, reading)).fetchone()
            if row and row[0] & required == required:
                found[base, reading].add(landmark)

    by_code, by_word = defaultdict(set), defaultdict(set)
    for word, reading in found:
        by_word[word].add(reading)
        by_code[reading.replace("'", "")].add(word)
    # Existing curated readings and cities already have separate admission rules.
    existing = set(db.execute("SELECT word,reading FROM overlay_order"))
    cities = {row[0][:-1] for row in db.execute(
        "SELECT word FROM entries WHERE substr(word,-1,1)='市' AND length(word) BETWEEN 3 AND 5")}
    return sorted(
        (reading, word, sorted(more)) for (word, reading), more in found.items()
        if (word, reading) not in existing and word not in cities and len(by_word[word]) == 1
        and len(by_code[reading.replace("'", "")]) == 1
    )


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("database", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--evidence", type=Path)
    args = parser.parse_args()
    db = sqlite3.connect(args.database.resolve().as_uri() + "?mode=ro", uri=True)
    try:
        rows = collect(db)
    finally:
        db.close()
    data = "".join(f"{word}\t{reading}\n" for reading, word, _ in rows).encode()
    args.output.write_bytes(data)
    if args.evidence:
        lines = (f"{word}\t{reading}\t{','.join(more)}\n" for reading, word, more in rows)
        args.evidence.write_bytes("".join(lines).encode())
    print(len(rows), len(data), hashlib.sha256(data).hexdigest())


if __name__ == "__main__":
    main()
