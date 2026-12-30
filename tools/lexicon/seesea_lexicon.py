# SPDX-License-Identifier: LGPL-2.1-or-later
"""Seesea Lexicon 1.1. Deterministic compiler, no network or personal data."""
import argparse
from collections import Counter, defaultdict
import hashlib
import json
import math
from pathlib import Path
import re
import sqlite3
import struct
import unicodedata
import zlib

ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / "app/src/main/assets"
PIN = ASSETS / "usr/share/fcitx5/pinyin"
DEST = ASSETS / "lexicon"
SOURCES = ("daily-vocabulary", "personal-vocabulary", "common-readings",
           "hotwords", "verified-vocabulary", "music-vocabulary")
DIGITS = str.maketrans("abcdefghijklmnopqrstuvwxyz", "22233344455566677778889999")
READING = re.compile("[a-z]+(?:'[a-z]+)*")
HAN = re.compile("[一-鿿]+")
BASE = PIN / "t9-full.txt"
FREQ = ASSETS / "ranking/jieba-pos.tsv"
NATIVE = PIN / "dictionaries/bundled-all.dict"


# Paired fingerprints of the shipped dictionary and its libime text export.
NATIVE_PAIR = ("322304f44f6dc6c86ccb33d48bc37b702e59a7f346433ef4d5e51deb14690fd9",
               "501b1beb2cf443c2765aaa8d5ab471a21602d6b1f9af474356c2e7aa279976c8")
LEGACY_KEYS = {"233354": "阿德利", "426946645426": "高行健",
               "49559397": "关于莉莉周的一切", "5328539": "可不可以"}


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def digits(py):
    return py.replace("'", "").translate(DIGITS)


def normal(word, reading):
    # NFC retains distinctions such as compatibility spelling and case in product names.
    word = unicodedata.normalize("NFC", word.strip())
    py = re.sub(r"[\s’'＇]+", "'", reading.lower().strip().replace("u:", "v").replace("ü", "v"))
    if not word or not READING.fullmatch(py) or any(unicodedata.category(c) in ("Cc", "Cf") for c in word):
        raise ValueError((word, py))
    return word, py


def lines(file):
    with file.open(encoding="utf-8-sig") as stream:
        for line in stream:
            if line.strip() and not line.startswith("#"):
                yield line.rstrip("\r\n")


def read_pairs(aliases=None):
    for line in lines(BASE):
        key, data = line.split("=", 1)
        parts = data.split("|")
        if len(parts) % 2:
            raise ValueError(key)
        for word, reading in zip(parts[::2], parts[1::2]):
            pair = normal(word, reading)
            if digits(pair[1]) != key:
                if LEGACY_KEYS.get(key) != pair[0]:
                    raise ValueError(f"unexpected alias {key} for {pair}")
                if aliases is not None:
                    aliases.append((key, pair))
            yield pair


def source(name):
    return ASSETS / "dictionaries" / (name + ".tsv")


def overlay():
    result = {}
    counts = Counter()
    rejected = []
    for name in SOURCES:
        for row in lines(source(name)):
            cols = row.split("\t")
            if cols[0] == "词语":
                continue
            if name == "hotwords":
                cols = cols[1:]
            if len(cols) < 2:
                raise ValueError(f"missing reading in {name}: {row!r}")
            counts[name] += 1
            try:
                pair = normal(*cols[:2])
                if len(pair[0]) != pair[1].count("'") + 1:
                    raise ValueError()
            except ValueError:
                rejected.append([name, *cols[:2]])
                continue
            category = cols[2] if len(cols) > 2 else ""
            sources, labels = result.setdefault(pair, ([], []))
            if name not in sources:
                sources.append(name)
            if category and category not in labels:
                labels.append(category)
    if rejected:
        raise ValueError(f"invalid readings: {rejected[:5]}")
    return result, counts, rejected


def frequency():
    return {word: int(freq) for word, _, freq in (r.split("\t") for r in lines(FREQ))}


# Editorial floors are ranking hints, not invented corpus frequencies. Runtime
# order still protects first matches, pins and explicit readings.
MODERN_FLOORS = {
    ("微信", "wei'xin"): 148, ("小红书", "xiao'hong'shu"): 128,
    ("抖音", "dou'yin"): 128, ("夸克", "kua'ke"): 124,
}
# Only explicitly reviewed false positives. Preserve other readings and source records.
REJECT_PAIRS = {("跨克", "kua'ke")}
ENTITY_LABELS = {"品牌", "科技品牌", "浙江地名", "全国地名", "世界地理", "国家",
                 "浙江区县", "浙江地理", "人文景观", "自然景观", "历史人物", "景点"}


def grade(pair, freq, curated, *, user=False):
    """Offline review tier. Never conflate static personal-vocabulary with user data."""
    if user:
        return "U"
    names, tags = curated.get(pair, ((), ()))
    count = freq.get(pair[0], 0)
    if pair in MODERN_FLOORS or ENTITY_LABELS.intersection(tags):
        return "C"
    if count >= 5000:
        return "A"
    if count >= 100 or "daily-vocabulary" in names or any(t.startswith("日常") for t in tags):
        return "B"
    if tags or "music-vocabulary" in names or "personal-vocabulary" in names:
        return "D"
    return "E"


def rank(pair, freq, curated):
    word, py = pair
    sources = curated.get(pair, ((), ()))[0]
    # Source count must never act as a vote. One common frequency scale for both layouts.
    bonus = 4 if "daily-vocabulary" in sources else 1 if "verified-vocabulary" in sources else 0
    score = round(16 * math.log2(1 + freq.get(word, 0))) + bonus
    return max(score, MODERN_FLOORS.get(pair, 0))


def encode(groups):
    syllables = sorted({s for group in groups.values() for _, py in group for s in py.split("'")})
    ids = {v: i for i, v in enumerate(syllables)}
    payload = bytearray()
    for syl in syllables:
        payload.extend(bytes([len(syl)]) + syl.encode("ascii"))
    for key, entries in sorted(groups.items()):
        payload.extend(struct.pack("<BH", len(key), len(entries)))
        payload.extend(key.encode("ascii"))
        for word, py in entries:
            text = word.encode("utf-16le")
            parts = py.split("'")
            payload.extend(bytes([len(text)//2, len(parts)]))
            payload.extend(text)
            payload.extend(struct.pack("<%dH" % len(parts), *(ids[x] for x in parts)))
    return struct.pack("<4sIIII", b"SLX1", len(syllables), len(groups),
                       sum(map(len, groups.values())), zlib.crc32(payload)) + payload


def input_hashes():
    return {f.relative_to(ASSETS).as_posix(): digest(f) for f in [BASE, FREQ, *map(source, SOURCES)]}


def compile_runtime(dest, db=None):
    if db is None:
        curated, counts, rejected = overlay()
        freq = frequency()
        inputs = input_hashes()
    else:
        if db.execute("PRAGMA user_version").fetchone()[0] != 1:
            raise ValueError("unsupported master version")
        metadata = dict(db.execute("SELECT name,value FROM metadata"))
        counts = json.loads(metadata["sourceRows"])
        inputs = json.loads(metadata["inputs"])
        rejected = []
        freq = {}
        # Restore source order separately from word identity. Legacy aliases
        # are valid lookup keys, not pronunciations or extra frequency votes.
        curated = {}
        for w, py, mask, tags, weight in db.execute("""
                SELECT e.word,e.reading,e.sources,r.labels,e.frequency
                FROM overlay_order r JOIN entries e USING(word,reading) ORDER BY r.position"""):
            curated[w, py] = ([s for i, s in enumerate(SOURCES) if mask & (4 << i)], tags.split(",") if tags else [])
            freq[w] = weight
    groups = defaultdict(dict)
    raw = 0
    aliases = []
    if db is None:
        pairs = read_pairs(aliases)
    else:
        aliases = [(code, (w, py)) for code, w, py in db.execute("SELECT code,word,reading FROM aliases ORDER BY rowid")]
        pairs = db.execute("SELECT word,reading FROM full_order ORDER BY position")
    for pair in pairs:
        raw += 1
        if pair in REJECT_PAIRS:
            raise ValueError(f"reviewed nonword in full source: {pair}")
        groups[digits(pair[1])][pair] = None
    unique = sum(map(len, groups.values()))
    for key, pair in aliases:
        groups[key][pair] = None
    rows = []
    compact = 0
    for pair, (sources, labels) in curated.items():
        word, py = pair
        if pair in REJECT_PAIRS:
            raise ValueError(f"reviewed nonword in overlay: {pair} from {sources}")
        # Keep long titles for speech but don't flood the keyboard's prefix index.
        if 2 <= len(word) <= 16 and HAN.fullmatch(word) and not (sources == ["music-vocabulary"] and len(word) > 2):
            groups[digits(py)][pair] = None
            compact += 1
        rows.append("\t".join([word, py, ",".join(labels), ",".join(sources),
                               str(rank(pair, freq, curated))]))
    # The consolidated master includes independently attested geographical names.
    # A checked projection keeps the source-only build independent of that large file.
    places = Path(__file__).with_name("place-questions.generated.tsv").read_bytes()
    if db is not None and db.execute("SELECT 1 FROM origins WHERE source='optional/zhwiki'").fetchone():
        from place_questions import collect
        derived = "".join(f"{word}\t{reading}\n" for reading, word, _ in collect(db)).encode()
        if derived != places:
            raise ValueError("stale place projection, regenerate using place_questions.py")
    seen_places = set()
    for line in places.decode().splitlines():
        word, reading = normal(*line.split("\t"))
        key = reading.replace("'", "")
        if key in seen_places or not 2 <= len(word) <= 4 or len(word) != len(reading.split("'")):
            raise ValueError("ambiguous or malformed place reading: " + line)
        seen_places.add(key)
        rows.append(f"{word}\t{reading}\t自然地名\tzhwiki-place\t0")
    # Existing engine order is stable. Full and mixed matching share bounded reranking at runtime.
    packed = encode(groups)
    files = {"full.slx": packed, "readings.tsv": ("\n".join(rows)+"\n").encode()}
    stats = dict(format="SLX1", version="1.1", sourceRows=counts,
                 overlayTiers=dict(sorted(Counter(grade(pair, freq, curated) for pair in curated).items())),
                 overlayDuplicates=sum(counts.values()) - len(curated), uniqueOverlay=len(curated),
                 aliases=aliases, rejected=rejected, compactRows=compact, originalRows=raw, originalUnique=unique,
                 keys=len(groups), fullRows=sum(map(len, groups.values())), bytes=len(packed),
                 placeRows=len(seen_places), placeSource=hashlib.sha256(places).hexdigest(),
                 inputs=inputs,
                 outputs={name: hashlib.sha256(data).hexdigest() for name, data in files.items()})
    files["manifest.json"] = (json.dumps(stats, ensure_ascii=False, indent=2)+"\n").encode()
    dest.mkdir(parents=True, exist_ok=True)
    for name, data in files.items():
        target = dest / name
        if not target.exists() or target.read_bytes() != data:
            target.write_bytes(data)
    print({k:v for k,v in stats.items() if k not in ("inputs","outputs","rejected")}, "rejected", len(rejected))

def master(dump, output):
    """Build an offline source-of-truth snapshot. Native weights remain separate from frequency."""
    if output.exists():
        raise FileExistsError(output)
    if (digest(NATIVE), digest(dump)) != NATIVE_PAIR:
        raise ValueError("native dictionary and export must match the reviewed SHA-256 pair")
    freq = frequency()
    curated, counts, rejected = overlay()
    db = sqlite3.connect(output)
    db.executescript("""
        PRAGMA journal_mode=MEMORY;
        PRAGMA cache_size=-131072;
        CREATE TABLE metadata(name TEXT PRIMARY KEY,value TEXT) WITHOUT ROWID;
        CREATE TABLE entries(word TEXT, reading TEXT, sources INTEGER, native_score TEXT,
            frequency INTEGER, PRIMARY KEY(word,reading)) WITHOUT ROWID;
        CREATE TABLE tags(word TEXT, reading TEXT, category TEXT, PRIMARY KEY(word,reading,category)) WITHOUT ROWID;
        CREATE TABLE origins(mask INTEGER PRIMARY KEY, source TEXT, sha256 TEXT);
        CREATE TABLE aliases(code TEXT,word TEXT,reading TEXT, PRIMARY KEY(code,word,reading));
        CREATE TABLE full_order(position INTEGER PRIMARY KEY,word TEXT,reading TEXT);
        CREATE TABLE overlay_order(position INTEGER PRIMARY KEY,word TEXT,reading TEXT,labels TEXT);
        CREATE VIEW native_export AS SELECT word,reading,native_score FROM entries WHERE sources & 1;
        PRAGMA user_version=1;
    """)
    db.executemany("INSERT INTO metadata VALUES(?,?)",
                   [("sourceRows", json.dumps(counts)), ("inputs", json.dumps(input_hashes())),
                    ("nativeDump", digest(dump)), ("version", "1.1")])
    paths = [NATIVE, BASE, *map(source, SOURCES)]
    for i, path in enumerate(paths):
        db.execute("INSERT INTO origins VALUES(?,?,?)", (1 << i, str(path.relative_to(ASSETS).as_posix()), digest(path)))
    def native():
        for line in lines(dump):
            word, py, score = line.rsplit(" ", 2)
            if not math.isfinite(float(score)):
                raise ValueError(line)
            word, py = normal(word, py)
            yield word, py, 1, score, freq.get(word, 0)
    def additions():
        aliases = []
        for word, py in read_pairs(aliases):
            yield word, py, 2, None, freq.get(word, 0)
        db.executemany("INSERT OR IGNORE INTO aliases VALUES(?,?,?)", ((code, *pair) for code, pair in aliases))
        for (word, py), (names, labels) in curated.items():
            mask = sum(4 << SOURCES.index(name) for name in names)
            yield word, py, mask, None, freq.get(word, 0)
    for batch in (native(), additions()):
        db.executemany("""INSERT INTO entries VALUES(?,?,?,?,?) ON CONFLICT(word,reading)
            DO UPDATE SET sources=entries.sources|excluded.sources""", batch)
    db.executemany("INSERT INTO tags VALUES(?,?,?)", ((*pair, label) for pair, (_, labels) in curated.items()
                                                      for label in labels))
    db.executemany("INSERT INTO full_order VALUES(?,?,?)",
                   ((i, *pair) for i, pair in enumerate(read_pairs())))
    db.executemany("INSERT INTO overlay_order VALUES(?,?,?,?)",
                   ((i, *pair, ",".join(labels)) for i, (pair, (_, labels)) in enumerate(curated.items())))
    db.commit()
    stats = dict(unique=db.execute("SELECT count(*) FROM entries").fetchone()[0],
                 words=db.execute("SELECT count(DISTINCT word) FROM entries").fetchone()[0],
                 overlaps=db.execute("SELECT count(*) FROM entries WHERE (sources & (sources-1)) != 0").fetchone()[0],
                 native=db.execute("SELECT count(*) FROM entries WHERE sources & 1").fetchone()[0],
                 aliases=db.execute("SELECT count(*) FROM aliases").fetchone()[0],
                 rejected=len(rejected), sample=rejected[:8])
    print(json.dumps(stats, ensure_ascii=False))
    return db


def export_native(db, dest):
    """Keep libime scores and exclude rows reserved for other input paths."""
    with dest.open("x", encoding="utf8", newline="\n") as out:
        for word, reading, score in db.execute(
                "SELECT word,reading,native_score FROM native_export ORDER BY word,reading"):
            out.write(f"{word} {reading} {score}\n")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", type=Path, default=DEST)
    parser.add_argument("--native-dump", type=Path)
    parser.add_argument("--master", type=Path)
    parser.add_argument("--from-master", type=Path)
    parser.add_argument("--export-native", type=Path, help="Write libime text from --from-master")
    args = parser.parse_args()
    if args.export_native and not args.from_master:
        parser.error("--export-native requires --from-master")
    if args.from_master and (args.master or args.native_dump):
        parser.error("--from-master cannot be combined with --master or --native-dump")
    if bool(args.master) != bool(args.native_dump):
        parser.error("pass --master with --native-dump")
    if args.from_master:
        db = sqlite3.connect(args.from_master.resolve().as_uri() + "?mode=ro", uri=True)
        try:
            compile_runtime(args.output, db)
            if args.export_native:
                export_native(db, args.export_native)
        finally:
            db.close()
    elif args.master:
        import tempfile
        if args.master.exists():
            raise FileExistsError(args.master)
        with tempfile.TemporaryDirectory(dir=args.master.parent) as folder:
            snapshot = Path(folder) / "master.sqlite"
            db = master(args.native_dump, snapshot)
            try:
                compile_runtime(args.output, db)
            finally:
                db.close()
            snapshot.rename(args.master)
    else:
        compile_runtime(args.output)
