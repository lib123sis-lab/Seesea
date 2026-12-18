#!/usr/bin/env python3
"""Deterministically prepare attested optional game packs without overriding the LM."""
import csv
import hashlib
import json
import re
from pathlib import Path
ROOT = Path(__file__).resolve().parents[2]
DATA = ROOT / 'data/lexicon/games'

def prepare():
    sources = json.loads((DATA/'sources.json').read_text(encoding='utf-8'))
    with (DATA/'entries.tsv').open(encoding='utf-8') as stream:
        rows = list(csv.DictReader(stream, delimiter='\t'))
    seen = set()
    for row in rows:
        key = row['pack'], row['word']  # One canonical reading per visible name and pack.
        assert key not in seen and row['source'] in sources['sources']
        assert row['pack'] in ('roco-world', 'pns') and re.fullmatch(r"[a-z]+(?:'[a-z]+)*", row['pinyin'])
        assert not any(c.isspace() for c in row['word'])
        seen.add(key)
    packs = []
    cases = []
    for pack in ('roco-world', 'pns'):
        entries = sorted((r for r in rows if r['pack'] == pack), key=lambda r: (r['word'], r['pinyin']))
        text = ''.join(f"{r['word']} {r['pinyin']} 0\n" for r in entries)
        (DATA/(pack+'.txt')).write_text(text, encoding='utf-8', newline='\n')
        packs.append({'id': pack, 'entries': len(entries), 'textSha256': hashlib.sha256(text.encode()).hexdigest(), 'defaultEnabled': False})
        queries = set()
        # Prefer punctuation-free everyday spelling in regression targets; retain canonical variants in the pack.
        for row in sorted(entries, key=lambda r: ('·' in r['word'] or '：' in r['word'], r['word'])):
            forms = [('full', row['pinyin'].replace("'", '')), ('initials', ''.join(s[0] for s in row['pinyin'].split("'")))]
            if row['word'] in ('比安卡', '比安卡晖暮'):
                forms.append(('boundary', row['pinyin'])) # bi'an cannot be replaced with the incorrect syllable bian.
            for kind, query in forms:
                if query in queries: continue
                queries.add(query)
                cases.append({'id': f'{pack}-{len(queries):03d}', 'pack': pack, 'input': query, 'target': row['word'], 'kind': kind})
    manifest = {'version': 1, 'sourceSha256': hashlib.sha256((DATA/'entries.tsv').read_bytes()).hexdigest(),
        'nativeScore': 0, 'policy': 'Optional neutral supplements; no changes to base LM, daily vocabulary or private learning.', 'packs': packs}
    for name, value in [('manifest.json', manifest), ('regression.json', {'cases': cases})]:
        (DATA/name).write_text(json.dumps(value, ensure_ascii=False, indent=2)+'\n', encoding='utf-8', newline='\n')
    print(f'{len(rows)} attested entries; {len(cases)} actual full/initial inputs; native test pending')

if __name__ == '__main__': prepare()
