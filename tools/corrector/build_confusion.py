#!/usr/bin/env python3
"""Build the C1 confusion sets (same-pinyin / same-shape character pairs).

Reads the ``confusion`` data shipped by ``shibing624/pycorrector`` (Apache-2.0):

* ``same_pinyin.txt`` -- one row per reading: column 0 is the reference
  character, column 1 lists characters with the same syllable **and tone**,
  column 2 lists characters with the same syllable but a different tone.
  Every pair therefore shares one pinyin (tone optional); no cross-row pair is
  ever generated, so "different pinyin" pairs cannot enter the output.
* ``same_stroke.txt`` -- one row per shape family: column 0 is the reference
  character and every later column lists characters with a similar stroke
  pattern.

Both files are expanded into unordered character pairs and filtered:

1. both characters must be one code point inside CJK Unified Ideographs
   (U+4E00..U+9FFF, the basic block);
2. a character is never paired with itself;
3. each unordered pair is emitted once (``A\\tB`` with ``A < B`` by code point,
   bidirectional duplicates collapsed), keeping first-occurrence order;
4. at most ``--limit`` pairs per category (default 60000), truncated in source
   order.

Output is UTF-8, LF, no BOM, one ``A<TAB>B`` pair per line.  The script also
writes ``README.md`` with provenance, licence, the exact command and the
byte/sha256/line statistics.

Usage (from the repository root)::

    python tools/corrector/build_confusion.py \\
        --input-dir ../corrector-c1/src \\
        --output-dir app/src/main/assets/corrector
"""
from __future__ import annotations

import argparse
import hashlib
import json
import sys
from pathlib import Path

HAN_START = 0x4E00
HAN_END = 0x9FFF

SOURCE_URL = 'https://github.com/shibing624/pycorrector'
RAW_BASE = 'https://raw.githubusercontent.com/shibing624/pycorrector/master/pycorrector/data'
LICENSE_NAME = 'Apache License 2.0'
LICENSE_URL = 'https://github.com/shibing624/pycorrector/blob/master/LICENSE'

# (filename, output filename, title) in build order.
CATEGORIES = (
    ('same_pinyin.txt', 'same_pinyin.tsv', '同音字对（同音节，声调可不同）'),
    ('same_stroke.txt', 'same_stroke.tsv', '形近字对（笔画/结构相近）'),
)


def is_han(char: str) -> bool:
    return len(char) == 1 and HAN_START <= ord(char) <= HAN_END


def pair_key(first: str, second: str) -> tuple[str, str]:
    return (first, second) if first < second else (second, first)


def read_rows(path: Path, stats: dict) -> list[list[str]]:
    """Read a pycorrector confusion file into tab-split rows."""
    rows = []
    with path.open('r', encoding='utf-8-sig') as handle:
        for raw in handle:
            line = raw.rstrip('\r\n')
            stats['rawLines'] += 1
            stripped = line.strip()
            if not stripped:
                stats['blankLines'] += 1
                continue
            if stripped.startswith('#'):
                stats['commentLines'] += 1
                continue
            columns = [column.strip() for column in line.split('\t')]
            if not columns or not columns[0]:
                stats['malformedRows'] += 1
                continue
            rows.append(columns)
            stats['dataRows'] += 1
    return rows


def build_pairs(rows: list[list[str]], limit: int, stats: dict) -> list[tuple[str, str]]:
    seen: set[tuple[str, str]] = set()
    pairs: list[tuple[str, str]] = []
    truncated = False
    for columns in rows:
        base = columns[0]
        if len(base) != 1:
            stats['malformedRows'] += 1
            continue
        for column in columns[1:]:
            for other in column:
                stats['candidatePairs'] += 1
                if not (is_han(base) and is_han(other)):
                    stats['droppedNotHan'] += 1
                    continue
                if base == other:
                    stats['droppedSelf'] += 1
                    continue
                key = pair_key(base, other)
                if key in seen:
                    stats['droppedDuplicate'] += 1
                    continue
                if len(pairs) >= limit:
                    truncated = True
                    stats['droppedLimit'] += 1
                    continue
                seen.add(key)
                pairs.append(key)
    stats['truncated'] = truncated
    stats['keptPairs'] = len(pairs)
    stats['uniqueChars'] = len({char for pair in pairs for char in pair})
    return pairs


def write_pairs(path: Path, pairs: list[tuple[str, str]]) -> dict:
    lines = ''.join(f'{first}\t{second}\n' for first, second in pairs)
    payload = lines.encode('utf-8')
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(payload)
    return {
        'path': str(path),
        'bytes': len(payload),
        'lines': len(pairs),
        'sha256': hashlib.sha256(payload).hexdigest(),
    }


def build_readme(results: list[dict], command: str) -> str:
    total_bytes = sum(result['output']['bytes'] for result in results)
    total_lines = sum(result['output']['lines'] for result in results)
    lines = [
        '# 纠错混淆集（C1）',
        '',
        f'本目录是输入法「同音 + 形近」纠错候选的内置数据，由 '
        f'`tools/corrector/build_confusion.py` 从 [pycorrector]({SOURCE_URL}) '
        f'的 confusion 数据生成。',
        '',
        '## 来源与许可',
        '',
        f'- 上游：{SOURCE_URL}（数据文件 `pycorrector/data/same_pinyin.txt`、'
        f'`pycorrector/data/same_stroke.txt`）',
        f'- 上游许可：{LICENSE_NAME}（{LICENSE_URL}）',
        '- 本目录只保留「双方均为单个 CJK 基本区汉字」的无序字符对，不含上游的原始行；'
        '再分发时请随包保留上游许可声明。',
        '',
        '## 文件',
        '',
        '| 文件 | 含义 | 行数 | 字节 | sha256 |',
        '| --- | --- | ---: | ---: | --- |',
    ]
    for result in results:
        output = result['output']
        lines.append(f'| `{Path(output["path"]).name}` | {result["title"]} | '
                     f'{output["lines"]} | {output["bytes"]} | `{output["sha256"]}` |')
    lines += [
        f'| **合计** | | **{total_lines}** | **{total_bytes}** | |',
        '',
        '格式：UTF-8、LF、无 BOM，每行 `A<TAB>B`，同一对只出现一次，且 `A` 的码点小于 `B`。',
        '',
        '## 过滤规则',
        '',
        '1. `same_pinyin.txt`：每行是一个读音族（第 1 列同音同调、第 2 列同音异调），'
        '只在行内展开，因此每对都是同一拼音（声调可不同），不会产生纯异音对。',
        '2. 双方都必须是单个汉字且位于 CJK 基本区（U+4E00–U+9FFF）。',
        '3. 去掉自反对（A,A）与重复对；A→B 与 B→A 只保留一条。',
        '4. 每类最多 `--limit` 对（默认 60000），按上游文件出现顺序截断。',
        '',
        '## 生成',
        '',
        '```bash',
        command,
        '```',
        '',
        '统计（含逐条丢弃数）见 `docs/development-v058/C1-confusion-sets.md`。',
        '',
    ]
    return '\n'.join(lines)


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument('--input-dir', type=Path, required=True,
                        help='directory containing same_pinyin.txt / same_stroke.txt')
    parser.add_argument('--output-dir', type=Path, default=Path('app/src/main/assets/corrector'),
                        help='output directory for the .tsv files and README.md')
    parser.add_argument('--limit', type=int, default=60000,
                        help='maximum pairs per category (default 60000)')
    parser.add_argument('--json', type=Path, help='optional path for a machine-readable stats report')
    args = parser.parse_args(argv)

    results = []
    for source_name, output_name, title in CATEGORIES:
        source = args.input_dir / source_name
        if not source.is_file():
            parser.error(f'missing input file: {source}')
        stats = {key: 0 for key in ('rawLines', 'blankLines', 'commentLines', 'dataRows',
                                    'malformedRows', 'candidatePairs', 'droppedNotHan',
                                    'droppedSelf', 'droppedDuplicate', 'droppedLimit')}
        stats['truncated'] = False
        rows = read_rows(source, stats)
        pairs = build_pairs(rows, args.limit, stats)
        output = write_pairs(args.output_dir / output_name, pairs)
        results.append({
            'source': source_name,
            'title': title,
            'stats': stats,
            'output': output,
            'sample': [f'{first}{second}' for first, second in pairs[:20]],
        })

    command = ('python tools/corrector/build_confusion.py '
               f'--input-dir {args.input_dir.as_posix()} '
               f'--output-dir {args.output_dir.as_posix()} '
               f'--limit {args.limit}')
    display_command = ('python tools/corrector/build_confusion.py '
                       '--input-dir <pycorrector-data-dir> '
                       '--output-dir app/src/main/assets/corrector '
                       f'--limit {args.limit}')
    readme = build_readme(results, display_command)
    readme_path = args.output_dir / 'README.md'
    readme_path.write_text(readme, encoding='utf-8')

    payload = {
        'sources': {
            'same_pinyin.txt': f'{RAW_BASE}/same_pinyin.txt',
            'same_stroke.txt': f'{RAW_BASE}/same_stroke.txt',
        },
        'license': LICENSE_NAME,
        'licenseUrl': LICENSE_URL,
        'command': command,
        'limit': args.limit,
        'categories': [
            {
                'source': result['source'],
                'output': result['output']['path'],
                'bytes': result['output']['bytes'],
                'lines': result['output']['lines'],
                'sha256': result['output']['sha256'],
                'stats': result['stats'],
                'sample': result['sample'],
            }
            for result in results
        ],
    }
    if args.json:
        args.json.parent.mkdir(parents=True, exist_ok=True)
        args.json.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    json.dump(payload, sys.stdout, ensure_ascii=False, indent=2)
    sys.stdout.write('\n')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
