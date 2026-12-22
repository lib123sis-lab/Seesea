"""Build offline prefix completions from FrequencyWords 2018 <lang>_50k.txt."""
import pathlib
import struct
import sys

def build(lang, source, target):
    choices = {}
    for i, row in enumerate(source.read_text(encoding='utf8', errors='replace').splitlines()):
        if i >= 20000:
            break
        word, count = row.rsplit(' ', 1)
        assert count.isdigit()
        if not word.isalpha() or not 2 <= len(word) <= 25:
            continue
        if lang == 'ru' and not all('а' <= c <= 'я' or c == 'ё' for c in word):
            continue
        for j in range(1, len(word)):
            values = choices.setdefault(word[:j], [])
            if len(values) < 6 and word not in values:
                values.append(word)
    assert i >= 19999
    data = bytearray()
    offsets = [0]
    for prefix, words in sorted(choices.items()):
        data.extend('\t'.join([prefix] + words).encode('utf8'))
        offsets.append(len(data))
    target.write_bytes(struct.pack('>I', len(offsets)) +
                       struct.pack('>%dI' % len(offsets), *offsets) + data)
    print(lang, len(choices), len(data))

if __name__ == '__main__':
    for lang in ('fr','de','ru'):
        build(lang, pathlib.Path(sys.argv[1]) / f'{lang}_50k.txt',
              pathlib.Path('app/src/main/assets/keyboards') / f'{lang}.bin')
