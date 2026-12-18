#!/usr/bin/env python3
"""Deterministic compact Chinese frequency trie from the pinned Jieba dictionary.

No networking or user data. Only BMP Han words participate; the runtime preserves
other characters verbatim. This resource is for translation input boundaries,
not the Fcitx5 pinyin dictionary or personal learning data.
"""
import argparse
from collections import deque
import hashlib
import math
from pathlib import Path
import struct

def han(c):
    return '\u3400' <= c <= '\u9fff' or '\uf900' <= c <= '\ufaff'

def build(source):
    entries = {}
    total = 0
    for line in source.decode('utf-8').splitlines():
        fields = line.split()
        if len(fields) < 2:
            continue
        word, frequency = fields[0], int(fields[1])
        if frequency <= 0:
            continue
        total += frequency
        if all(map(han, word)):
            entries[word] = frequency
    assert len(entries) > 100000 and total > 0
    nodes = [{'children': {}, 'score': -math.inf, 'char': 0}]
    for word, frequency in sorted(entries.items()):
        index = 0
        for char in word:
            children = nodes[index]['children']
            if char not in children:
                children[char] = len(nodes)
                nodes.append({'children': {}, 'score': -math.inf, 'char': ord(char)})
            index = children[char]
        nodes[index]['score'] = math.log(frequency / total)
    # Breadth-first numbering makes every sibling set a sorted contiguous range.
    order, queue = [], deque([0])
    while queue:
        index = queue.popleft()
        order.append(index)
        queue.extend(child for _, child in sorted(nodes[index]['children'].items()))
    positions = {old: new for new, old in enumerate(order)}
    minimum = math.log(min(entries.values()) / total)
    output = bytearray(struct.pack('>4sIfI', b'CWB1', len(nodes), minimum, max(map(len, entries))))
    for old in order:
        node = nodes[old]
        children = sorted(node['children'].items())
        first = positions[children[0][1]] if children else 0
        output += struct.pack('>IHHf', first, len(children), node['char'], node['score'])
    return bytes(output), len(entries), len(nodes)

if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--source', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    raw = args.source.read_bytes()
    result, words, nodes = build(raw)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_bytes(result)
    print(f'Chinese boundary dictionary: {words} words, {nodes} nodes, {len(result)} bytes')
    print('source_sha256', hashlib.sha256(raw).hexdigest())
    print('output_sha256', hashlib.sha256(result).hexdigest())
