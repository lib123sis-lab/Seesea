# SPDX-License-Identifier: LGPL-2.1-or-later
"""Build a single offline master. Only the original runtime projections go into the APK."""
import argparse
from collections import defaultdict
import json
import math
from pathlib import Path
import sqlite3
from tempfile import TemporaryDirectory
import unicodedata

from calibrate_readings import reading_fixes, recover
from canonical_index import sources
from seesea_lexicon import ASSETS, DEST, NATIVE, compile_runtime, digest, input_hashes, normal
from unified_training import records

# Reviewed libime 1.1.12 exports, in addition to the binary file checks in the app catalogs.
EXPORTS = {
    "zhwiki": "11a8a4f88af98e77796ee3258da194718cc05fba8af1d7ab9e513f1eaa9b31b2",
    "zhwikisource": "3db8e8d6373f910ddf24f88dc8802f30806f6e0ea04a1074ac064e26493f0bb0",
    "zhwiktionary": "a7c51962d5f3be6d6feb19d06c064c479d12291f15783e070d839ef8426b192a",
    "pns": "3bf69039b95549f5a0b19e2caaac83de4931fce346dc929a07bc629286e27bf0",
    "roco-world": "208250a6453700ae6c74756ec3706f2551f99306baaf0ac31299f35a208377ed",
}
WRITE = """INSERT INTO entries(word,reading,sources,frequency) VALUES(?,?,?,0)
    ON CONFLICT(word,reading) DO UPDATE SET sources=entries.sources|excluded.sources"""


def checked_packs(directory):
    found = set()
    for catalog, key in [('downloads', 'resources'), ('game-packs', 'packs')]:
        data = ASSETS / 'dictionaries' / catalog / 'manifest.json'
        for info in json.loads(data.read_text(encoding='utf8'))[key]:
            name = info['id']
            if name in found or name not in EXPORTS:
                raise ValueError(name)
            found.add(name)
            binary = directory / info.get('filename', name + '.dict')
            if catalog == 'game-packs' and not binary.is_file():
                binary = ASSETS.parents[3] / 'data/lexicon/games/distribution' / (name + '.dict')
            export = directory / (name + '.txt')
            if binary.stat().st_size != info['bytes'] or digest(binary) != info['sha256'] or digest(export) != EXPORTS[name]:
                raise ValueError('not the reviewed binary/export pair: ' + name)
            yield info, export
    if found != set(EXPORTS):
        raise ValueError('incomplete pack list')


def register(db, name, sha):
    mask = db.execute('SELECT max(mask) FROM origins').fetchone()[0] * 2
    if mask >= (1 << 63):
        raise ValueError('exhausted source masks')
    db.execute('INSERT INTO origins VALUES(?,?,?)', (mask, name, sha))
    return mask


def add_pack(db, info, export):
    mask = register(db, 'optional/' + info['id'], info['sha256'])
    db.execute('INSERT INTO packs VALUES(?,?,?)', (mask, digest(export), json.dumps(info, ensure_ascii=False)))
    count = 0
    with export.open(encoding='utf8') as rows:
        for count, line in enumerate(rows, 1):
            word, code, weight = line.rstrip('\r\n').rsplit(' ', 2)
            if not math.isfinite(float(weight)):
                raise ValueError('bad score')
            pair = normal(word, code)
            db.execute(WRITE, (*pair, mask))
            db.execute('INSERT INTO pack_order VALUES(?,?,?,?,?)', (mask, count, *pair, weight))
    if not count or count != info.get('entryCount', info.get('entries')):
        raise ValueError(('row count', info['id'], count))
    print(info['id'], count, flush=True)


def add_auxiliary(db):
    by_char = defaultdict(set)
    for line in (ASSETS / 'pinyin/syllable-chars.tsv').read_text(encoding='utf8').splitlines():
        if line and not line.startswith('#'):
            syllable, chars = line.split('\t')[:2]
            for char in chars:
                by_char[char].add(syllable)
    masks = {}
    fixes = reading_fixes()
    for name, word, spelling in records():
        # Never count a generated index as another vote for its own inputs.
        if name in ('lexicon/readings', 't9-full') or name.startswith('dictionaries/'):
            continue
        if name not in masks:
            file = 'dictionaries/' + name if name.endswith('.txt') else name + '.tsv'
            masks[name] = register(db, file, digest(ASSETS / file))
        mask = masks[name]
        try:
            word, code = normal(word, spelling)
        except ValueError:
            db.execute('INSERT INTO unsegmented VALUES(?,?,?)', (mask, word, spelling))
            continue
        if "'" not in code and len(word) > 1:
            code = fixes.get((word, code)) or recover(word, code, by_char)
            if not code:
                db.execute('INSERT INTO unsegmented VALUES(?,?,?)', (mask, word, spelling))
                continue
        db.execute(WRITE, (word, code, mask))


def add_layouts(db):
    for kind, file, rows in sources():
        name = file.relative_to(ASSETS).as_posix()
        cursor = db.execute("INSERT INTO layouts(kind,path,sha256) VALUES(?,?,?)", (kind, name, digest(file)))
        def items():
            for position, (code, value, rank) in enumerate(rows):
                if not code or not value:
                    raise ValueError(name)
                yield (cursor.lastrowid, position, unicodedata.normalize('NFC', code),
                       unicodedata.normalize('NFC', value), rank)
        db.executemany('INSERT INTO mappings VALUES(?,?,?,?,?)', items())
        print(name, flush=True)


def build(db, directory):
    meta = dict(db.execute('SELECT name,value FROM metadata'))
    if json.loads(meta['inputs']) != input_hashes() or db.execute(
            'SELECT sha256 FROM origins WHERE mask=1').fetchone() != (digest(NATIVE),):
        raise ValueError('rebuild the base master from current inputs')
    db.executescript("""
        PRAGMA cache_size=-180000;
        PRAGMA journal_mode=MEMORY;
        CREATE TABLE packs(mask INTEGER PRIMARY KEY, export_sha256 TEXT, info TEXT);
        CREATE TABLE pack_order(mask INTEGER, position INTEGER, word TEXT, reading TEXT, weight TEXT,
            PRIMARY KEY(mask,position)) WITHOUT ROWID;
        CREATE TABLE unsegmented(mask INTEGER, word TEXT, original TEXT);
        CREATE TABLE layouts(id INTEGER PRIMARY KEY, kind TEXT, path TEXT UNIQUE, sha256 TEXT);
        CREATE TABLE mappings(layout INTEGER, position INTEGER, code TEXT, value TEXT, rank TEXT,
            PRIMARY KEY(layout,position)) WITHOUT ROWID;
    """)
    add_auxiliary(db)
    bundled_mask = db.execute('SELECT sum(mask) FROM origins').fetchone()[0]
    for info, export in checked_packs(directory):
        add_pack(db, info, export)
    db.executescript(f"""
        CREATE VIEW vocabulary AS SELECT word,reading,sources,frequency,native_score,
            (sources & {bundled_mask}) != 0 AS bundled FROM entries;
        CREATE INDEX by_reading ON entries(reading,word);
    """)
    add_layouts(db)
    db.execute('CREATE INDEX by_code ON mappings(layout,code,position)')
    db.execute("""CREATE VIEW dictionary AS
        SELECT 'pinyin' AS kind, reading AS code, word AS value, bundled FROM vocabulary
        UNION ALL SELECT DISTINCT 'literal', original, word, 1 FROM unsegmented
        UNION ALL SELECT l.kind, m.code, m.value, 1 FROM mappings m JOIN layouts l ON m.layout=l.id
        GROUP BY l.kind,m.code,m.value""")
    db.commit()
    if db.execute('PRAGMA integrity_check').fetchall() != [('ok',)]:
        raise ValueError('integrity check')
    return dict(db.execute("""
        SELECT 'pairs',count(*) FROM entries UNION ALL
        SELECT 'optional_only',count(*) FROM vocabulary WHERE NOT bundled UNION ALL
        SELECT 'pack_rows',count(*) FROM pack_order UNION ALL
        SELECT 'unsegmented',count(*) FROM unsegmented UNION ALL
        SELECT 'layout_sources',count(*) FROM layouts UNION ALL
        SELECT 'layout_rows',count(*) FROM mappings"""))


def consolidate(base, directory, output):
    if output.exists():
        raise FileExistsError(output)
    with TemporaryDirectory(dir=output.parent) as folder:
        temp = Path(folder) / 'master.sqlite'
        src = sqlite3.connect(base.resolve().as_uri() + '?mode=ro', uri=True)
        db = sqlite3.connect(temp)
        try:
            src.backup(db)
            stats = build(db, directory)
            compile_runtime(Path(folder), db)
            for name in ('readings.tsv', 'full.slx', 'manifest.json'):
                if digest(Path(folder) / name) != digest(DEST / name):
                    raise ValueError('runtime mismatch: ' + name)
        finally:
            src.close()
            db.close()
        temp.rename(output)
        print(json.dumps(stats, ensure_ascii=False))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('base', type=Path)
    parser.add_argument('packs', type=Path)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    consolidate(args.base, args.packs, args.output)
