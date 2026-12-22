"""Build a lossless offline index by input system. Keep source identity, rank and optional scopes."""
import hashlib
import json
from pathlib import Path
import re
import sqlite3
import struct
import sys
import unicodedata
import zlib

from unified_training import ASSETS

PIN = ASSETS / 'usr/share/fcitx5/pinyin'


def keyboard(path):
    data = path.read_bytes()
    if len(data) < 8:
        raise ValueError(path)
    n, = struct.unpack_from('>I', data)
    if not 1 <= n <= (len(data) - 4) // 4:
        raise ValueError(path)
    offsets = struct.unpack_from('>%dI' % n, data, 4)
    body = memoryview(data)[4+n*4:]
    if offsets[0] or offsets[-1] != len(body):
        raise ValueError(path)
    for a, b in zip(offsets, offsets[1:]):
        if a >= b:
            raise ValueError(path)
        key, *values = bytes(body[a:b]).decode().split('\t')
        if not key or not values or not all(values):
            raise ValueError(path)
        for rank, value in enumerate(values):
            yield key, value, rank


def bits(data, width, n):
    pos = carry = size = 0
    for _ in range(n):
        while size < width:
            carry = carry << 8 | data[pos]
            pos += 1
            size += 8
        size -= width
        yield carry >> size
        carry &= (1 << size) - 1


def bucket(data):
    if len(data) < 32:
        raise ValueError('truncated T9 bucket')
    magic, ver, flags, nk, nw, sk, sp, rk, rp = struct.unpack_from('<4sHH6I', data)
    if magic != b'T9A1' or ver not in (1, 2, 3) or flags & 4 or len(data) != 32 + sk + sp:
        raise ValueError('unsupported T9 bucket')
    keys, pool = data[32:32+sk], data[32+sk:]
    if flags & 1:
        keys = zlib.decompress(keys, -15)
    if flags & 2:
        pool = zlib.decompress(pool, -15)
    if (len(keys), len(pool)) != (rk, rp):
        raise ValueError('truncated T9 bucket')
    width, nc = struct.unpack_from('<BH', pool)
    chars = list(map(chr, struct.unpack_from('<%dI' % nc, pool, 3)))
    body = memoryview(pool)[3 + 4*nc:]
    lengths = [n+1 for n in bits(body, ver+1, nw)]
    indices = bits(body[((ver+1)*nw+7)//8:], width, sum(lengths))
    prev = ''
    first = offset = used = 0
    for _ in range(nk):
        common, size = keys[offset:offset+2]
        offset += 2
        length = (size+1)//2
        code = prev[:common] + keys[offset:offset+length].hex()[:size]
        offset += length
        shift = 0
        while True:
            byte = keys[offset]
            offset += 1
            first += (byte & 127) << shift
            if byte < 128:
                break
            shift += 7
        count = keys[offset]
        offset += 1
        if first != used or not count or code <= prev or common > len(prev) or not re.fullmatch('[2-9]+', code):
            raise ValueError('invalid T9 range')
        prev = code
        for rank in range(count):
            yield code, ''.join(chars[next(indices)] for _ in range(lengths[used])), rank
            used += 1
    if used != nw:
        raise ValueError('missing words')


def t9():
    data = (PIN/'t9-all.t9a').read_bytes()
    index = (PIN/'t9-all.idx').read_text().splitlines()
    if 'sha256='+hashlib.sha256(data).hexdigest() not in index:
        raise ValueError('wrong T9 container')
    pos = 0
    for line in index:
        if not line.startswith('bucket='):
            continue
        item = dict(token.split('=', 1) for token in line.split())
        if int(item['offset']) != pos:
            raise ValueError('non-contiguous bucket')
        end = pos + int(item['length'])
        yield from bucket(data[pos:end])
        pos = end
    if pos != len(data):
        raise ValueError('incomplete index')


def text_rows(path):
    for line in path.read_text(encoding='utf-8-sig').splitlines():
        if not line or line.startswith('#'):
            continue
        if path.name == 't9-index.txt':
            key, values = line.split('=', 1)
            for rank, word in enumerate(values.split('|')):
                yield key, word, rank
        elif path.name.endswith('customphrase'):
            key, value = line.split('=', 1)
            code, _, weight = key.partition(',')
            yield code, value, weight
        elif path.suffix == '.tsv':
            key, word, *details = line.split('\t')
            yield key, word, '\t'.join(details)
        else:
            yield line, line, ''


def sources():
    for path in sorted((ASSETS/'keyboards').glob('*.bin')):
        yield path.stem, path, keyboard(path)
    for name, kind in [('ninekey/initials-priority.txt', 'initial-priority'),
                       ('ranking/word-lm-vocab.txt', 'lm-token')]:
        path = ASSETS/name
        yield kind, path, ((str(i), word, i) for i, word in enumerate(path.read_text(encoding='utf8').splitlines()))
    yield 'digits', PIN/'t9-all.t9a', t9()
    for name, kind in [('t9-index.txt','initial-digits'), ('t9-en.txt','en'), ('customphrase','shortcut')]:
        yield kind, PIN/name, text_rows(PIN/name)
    for name, kind in [
        ('ninekey/t9-syllables.tsv','syllable-digits'),
        ('ninekey/t9-chars.tsv','digits'), ('ninekey/t9-emoji.tsv','emoji'),
        ('ninekey/t9-abbrev.tsv','initial-digits'), ('ninekey/t9-hotword-initials.tsv','initial-digits'),
        ('ninekey/initials-ranked.tsv','initials'), ('ninekey/t9-polyphone.tsv','polyphone'),
        ('pinyin/abbrev-letters.tsv','initials'), ('pinyin/syllable-chars.tsv','syllable'),
        ('dictionaries/daily-customphrase','shortcut'), ('dictionaries/core-daily-phrases.txt','phrase'),
        ('ranking/english-bigram.tsv','en-next'), ('ranking/jieba-pos.tsv','pos')]:
        yield kind, ASSETS/name, text_rows(ASSETS/name)


def main(root, calibration, out):
    out.mkdir(parents=True, exist_ok=False)
    result = out/'index.sqlite'
    db = sqlite3.connect(result, uri=True)
    db.execute('PRAGMA cache_size=-100000')
    db.execute('PRAGMA temp_store=FILE')
    db.execute("ATTACH DATABASE ? AS raw", ((root/'words.db').resolve().as_uri()+'?mode=ro',))
    db.execute('CREATE TABLE evidence(kind TEXT, code TEXT, value TEXT, source TEXT, rank TEXT, original TEXT)')
    db.execute('CREATE TEMP TABLE fixes(word TEXT, old TEXT, new TEXT, PRIMARY KEY(word,old))')
    with (calibration/'recovered.tsv').open(encoding='utf8') as f:
        db.executemany('INSERT INTO fixes VALUES(?,?,?)', (line.rstrip().split('\t') for line in f))
    db.execute("""INSERT INTO evidence SELECT 'pinyin',coalesce(f.new,r.pinyin),r.word,r.source,r.weight,f.old
        FROM raw.reading r LEFT JOIN fixes f ON f.word=r.word AND f.old=r.pinyin""")
    for kind, path, rows in sources():
        name = path.relative_to(ASSETS).as_posix()
        def evidence():
            for key, value, rank in rows:
                if not key or not value:
                    raise ValueError((name, key, value))
                yield kind, unicodedata.normalize('NFC', key), unicodedata.normalize('NFC', value), name, rank, None
        before = db.total_changes
        db.executemany('INSERT INTO evidence VALUES(?,?,?,?,?,?)', evidence())
        print(name, db.total_changes-before, flush=True)
    db.execute('CREATE INDEX lookup ON evidence(kind,code,value,source)')
    db.execute("""CREATE VIEW canonical AS SELECT kind,code,value,count(*) occurrences,
        max(source NOT LIKE 'optional/%') bundled FROM evidence GROUP BY kind,code,value""")
    db.execute('CREATE TABLE provenance AS SELECT source,count(*) rows FROM evidence GROUP BY source')
    db.commit()
    report = dict(db.execute('SELECT source,rows FROM provenance'))
    summary = db.execute('SELECT count(*),sum(occurrences),sum(bundled=0) FROM canonical').fetchone()
    if sum(report.values()) != summary[1] or db.execute('PRAGMA integrity_check').fetchone() != ('ok',):
        raise ValueError('incomplete canonical index')
    db.close()
    (out/'summary.json').write_text(json.dumps(dict(counts=report, unique=summary[0], total=summary[1],
        optional_only=summary[2], packs=json.loads((root/'sources.json').read_text(encoding='utf8'))),
        indent=2, ensure_ascii=False), encoding='utf8')
    print(len(report), summary)


if __name__ == '__main__':
    main(*map(Path, sys.argv[1:]))
