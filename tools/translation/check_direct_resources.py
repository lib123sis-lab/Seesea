#!/usr/bin/env python3
"""Offline reproducibility gate; does not certify translation quality."""
import base64
import hashlib
import json
from pathlib import Path
from build_chinese_boundaries import build

ROOT = Path(__file__).resolve().parents[2]
DATA = ROOT / 'data/translation'
boundary = DATA / 'chinese-boundaries'
source = (boundary / 'dict.txt').read_bytes()
metadata = json.loads((boundary / 'sources.json').read_text())
assert hashlib.sha256(source).hexdigest() == metadata['sourceSha256']
generated, words, nodes = build(source)
assert generated == (boundary / 'chinese-boundaries.bin').read_bytes(), 'Boundary build differs'
assert hashlib.sha256(generated).hexdigest() == metadata['generatedSha256']
tokenizer = DATA / 'small100-direct'
conversion = json.loads((tokenizer / 'conversion.json').read_text())
for name, record in conversion['files'].items():
    file = ROOT / 'tests/translation' / name if name.endswith('goldens.tsv') else tokenizer / name
    raw = file.read_bytes()
    assert len(raw) == record['bytes'] and hashlib.sha256(raw).hexdigest() == record['sha256'], name
cases = json.loads((DATA / 'regression/direct-chinese.json').read_text(encoding='utf8'))['cases']
assert len(cases) >= 100 and len({c['id'] for c in cases}) == len(cases)
rows = []
for c in cases:
    assert c['source'] != c['target'] and 'ZH' in (c['source'], c['target'])
    assert c['concepts'] and not any(x in c['concepts'] for x in '\r\n\t')
    rows.append('\t'.join((c['source'], c['target'], base64.b64encode(c['text'].encode()).decode(), c['concepts'])))
expected = ('\n'.join(rows) + '\n').encode()
assert expected == (ROOT / 'tests/translation/direct-chinese-regression.tsv').read_bytes(), 'Regression source/TSV differ'
print(f'PASS: deterministic boundary build ({words} words/{nodes} nodes), tokenizer hashes, {len(cases)} authored direct-only cases; NOT a model-quality pass')
