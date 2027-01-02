# SPDX-License-Identifier: LGPL-2.1-or-later
"""Read CASIA text pages, aggregate frequent Han pairs, never export transcripts."""
import argparse
from collections import Counter
from pathlib import Path
import json
import struct
import zipfile


def lines(raw):
    n, = struct.unpack_from('<I', raw)
    kind = raw[4:8]
    cursor = n

    def take(fmt):
        nonlocal cursor
        values = struct.unpack_from('<' + fmt, raw, cursor)
        cursor += struct.calcsize('<' + fmt)
        return values

    if kind == b'WPTT':
        length, _, strokes = take('III')
        if length != len(raw)-n:
            raise ValueError('WPTT size')
        for _ in range(strokes):
            points, = take('H')
            cursor += points*4
        count, = take('H')
        for _ in range(count):
            used, = take('H')
            cursor += used*2
            chars, = take('H')
            yield raw[cursor:cursor+2*chars], used
            cursor += chars*2
    elif kind in (b'DGRL', b'DGR\x00'):
        size, depth = struct.unpack_from('<HH', raw, n-4)
        if size != 2 or depth not in (1, 8):
            raise ValueError('Unsupported DGRL encoding')
        _, _, count = take('III')
        for _ in range(count):
            chars, = take('I')
            labels = raw[cursor:cursor+2*chars]
            cursor += 2*chars
            _, _, h, w = take('IIII')
            cursor += h * ((w*depth+7)//8)
            yield labels, h
    else:
        raise ValueError(kind)
    if cursor != len(raw):
        raise ValueError((cursor, len(raw)))


def pairs(labels):
    prev = 0
    for i in range(0, len(labels), 2):
        token = labels[i:i+2].decode('gbk', 'replace')
        if len(token) == 1 and '\u4e00' <= token <= '\u9fff':
            if prev:
                yield (prev << 16) | ord(token)
            prev = ord(token)
        else:
            prev = 0


def named_pairs():
    """Reuse the shipped curated spellings, never personal dictionaries or test labels."""
    source = Path(__file__).resolve().parents[2] / 'app/src/main/assets/dictionaries/verified-vocabulary.tsv'
    for row in source.read_text(encoding='utf-8').splitlines():
        fields = row.split('\t')
        if len(fields) != 3 or not (fields[2].startswith('文学·') or fields[2].endswith(('人名', '地名', '地理'))):
            continue
        for left, right in zip(fields[0], fields[0][1:]):
            if '一' <= left <= '鿿' and '一' <= right <= '鿿':
                yield (ord(left) << 16) | ord(right)


def run(root, output, online):
    report = {}
    training = Counter()
    train_lines = set()
    for split in ('Train', 'Test'):
        seen = set()
        for prefix in ([''] if online else ['', 'HWDB']):
            for version in ('2.0','2.1','2.2'):
                name = prefix+version+split
                stats = Counter()
                with zipfile.ZipFile(root/(name+'.zip')) as z:
                    for item in z.infolist():
                        if item.is_dir():
                            continue
                        stats['pages'] += 1
                        for labels, value in lines(z.read(item)):
                            stats['lines'] += 1
                            stats['labels'] += len(labels)//2
                            stats['height_sum' if prefix else 'strokes'] += value
                            if labels in seen:
                                continue
                            seen.add(labels)
                            stats['unique_added'] += 1
                            if split == 'Train':
                                train_lines.add(labels)
                                training.update(set(pairs(labels)))
                            else:
                                if labels in train_lines:
                                    stats['seen_in_train'] += 1
                                    continue
                                for key in pairs(labels):
                                    stats['pairs'] += 1
                                    stats['supported'] += training[key] >= 4
                report[name] = dict(stats)
                print(name, stats, flush=True)
    frequent = sorted({k for k, v in training.items() if v >= 4} | set(named_pairs()))
    report['frequent'] = len(frequent)
    output.mkdir(parents=True, exist_ok=True)
    with (output/'ink-pairs.bin').open('wb') as f:
        f.write(struct.pack('>II', 0x49505031, len(frequent)))
        for key in frequent:
            f.write(struct.pack('>I', key))
    (output/'pages.json').write_text(json.dumps(report, indent=2), encoding='utf8')


if __name__ == '__main__':
    p = argparse.ArgumentParser()
    p.add_argument('root', type=Path)
    p.add_argument('output', type=Path)
    p.add_argument('--online', action='store_true')
    args = p.parse_args()
    run(args.root, args.output, args.online)
