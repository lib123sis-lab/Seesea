# SPDX-License-Identifier: LGPL-2.1-or-later
"""Compile the attributed upstream tables described in docs/SEESEA-KEYBOARD-ENGINES.md."""
import sys
import struct
from pathlib import Path
from collections import defaultdict

root = Path(sys.argv[1])
out = Path('app/src/main/assets/keyboards')
out.mkdir(exist_ok=True)

def write(name, words):
    data = bytearray()
    offsets = []
    for code in sorted(words):
        offsets.append(len(data))
        values = sorted(words[code], key=words[code].get, reverse=True)
        data.extend(('\t'.join([code, *values])).encode('utf8'))
    offsets.append(len(data))
    with (out / (name + '.bin')).open('wb') as stream:
        stream.write(struct.pack('>I', len(offsets)))
        for offset in offsets:
            stream.write(struct.pack('>I', offset))
        stream.write(data)
    print(name, len(words), sum(map(len,words.values())))

def rime(file):
    for line in (root/file).read_text(encoding='utf8').split('...\n',1)[1].splitlines():
        if not line or line.startswith('#') or '\t' not in line:
            continue
        text, code, *rest = line.split('\t')
        yield text, code, int(rest[0]) if rest and rest[0].isdigit() else 0

words = defaultdict(dict)
freq = defaultdict(int)
for text, code, weight in rime('wubi-wubi86.dict.yaml'):
    freq[text] = max(weight, freq[text])
    words[code][text] = weight
write('wubi', words)
words = defaultdict(dict)
for text, code, weight in rime('stroke-stroke.dict.yaml'):
    words[code][text] = max(weight, freq.get(text,0))
write('stroke', words)
words = defaultdict(dict)
for i in range(10):
    for line in (root/f'mozc-dictionary0{i}.txt').read_text(encoding='utf8').splitlines():
        code, _, _, cost, text, *_ = line.split('\t')
        if not code or not all('ぁ' <= x <= 'ゖ' or x=='ー' for x in code) or text==code:
            continue
        words[code][text] = max(-int(cost), words[code].get(text,-100000))
write('ja',words)
