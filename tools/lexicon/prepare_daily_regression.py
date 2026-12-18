#!/usr/bin/env python3
# SPDX-License-Identifier: LGPL-2.1-or-later
"""Derive a repeatable test set from preserved, licensed vocabulary, not invented corpus counts."""
import hashlib
import json
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SOURCE = ROOT / 'app/src/main/assets/dictionaries/daily-vocabulary.tsv'
BASELINE = ROOT / 'data/lexicon/v056/daily-v056.txt'
OUTPUT = ROOT / 'data/lexicon/v057'
# Context-specific polyphone mistakes present in the restored build input.
CORRECTIONS = {'多长时间': "duo'chang'shi'jian", '稍后重试': "shao'hou'chong'shi"}

def prepare():
    rows = [line.split('\t') for line in SOURCE.read_text(encoding='utf-8').splitlines()[1:] if line.strip()]
    counts = Counter(''.join(s[0] for s in CORRECTIONS.get(row[0], row[1]).split("'")) for row in rows)
    selected = rows[::5][:100]
    selected = [rows[0], *selected, *[r for r in rows if r[0] in CORRECTIONS]]
    cases = []
    seen = set()
    for word, original, category in selected:
        spelling = CORRECTIONS.get(word, original)
        for kind, query in [('full', spelling.replace("'", '')), ('initials', ''.join(s[0] for s in spelling.split("'")))]:
            if kind == 'initials' and counts[query] > 1:
                continue # Context-free collision cannot define two simultaneous preferred words.
            if query in seen:
                continue
            seen.add(query)
            cases.append({'id': f'daily-{len(cases)+1:03d}', 'input': query, 'target': word, 'kind': kind, 'category': category})
    assert len(cases) >= 100
    OUTPUT.mkdir(parents=True, exist_ok=True)
    fixture = {
        'source': SOURCE.relative_to(ROOT).as_posix(), 'sourceSha256': hashlib.sha256(SOURCE.read_bytes()).hexdigest(),
        'provenance': 'Deterministic subset of preserved manual vocabulary; not a frequency corpus or device result.',
        'context': 'empty; no personal history; conflicting abbreviations excluded', 'cases': cases,
    }
    (OUTPUT / 'daily-regression.json').write_text(json.dumps(fixture, ensure_ascii=False, indent=2)+'\n', encoding='utf-8', newline='\n')
    corrected = []
    changes = []
    for line in BASELINE.read_text(encoding='utf-8').splitlines():
        word, spelling, score = line.rsplit(maxsplit=2)
        if word in CORRECTIONS and spelling != CORRECTIONS[word]:
            changes.append({'word': word, 'before': spelling, 'after': CORRECTIONS[word], 'score': score})
            spelling = CORRECTIONS[word]
        corrected.append(f'{word} {spelling} {score}\n')
    assert len(changes) == 2
    (OUTPUT / 'daily-corrected.txt').write_text(''.join(corrected), encoding='utf-8', newline='\n')
    (OUTPUT / 'changes.json').write_text(json.dumps({
        'baselineSource': BASELINE.relative_to(ROOT).as_posix(), 'baselineSha256': hashlib.sha256(BASELINE.read_bytes()).hexdigest(),
        'changes': changes, 'frequencyPolicy': 'All original scores preserved; no changes to base dictionary/model or user history.',
        'evaluation': 'Execution results and APK integration are recorded separately in docs/development-v057/stage3.',
    }, ensure_ascii=False, indent=2)+'\n', encoding='utf-8', newline='\n')
    print(f'Prepared {len(cases)} actual-input targets and {len(changes)} spelling corrections; native/device evaluation still required.')

if __name__ == '__main__':
    prepare()
