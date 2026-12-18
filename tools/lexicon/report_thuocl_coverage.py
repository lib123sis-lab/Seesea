#!/usr/bin/env python3
"""Audit the THUOCL source tree against the eleven categories we ship.

Three independent columns are compared per category:

* the entry count declared in the upstream README;
* the rows actually present in ``data/THUOCL_<category>.txt`` (CR-only files
  included -- ``str.splitlines`` handles them);
* what the converter produced, taken from ``source-records.jsonl`` and
  ``unsupported.tsv`` of a ``prepare_thuocl.py`` run.

A category whose declared and actual row counts differ, or which is missing
from the source tree, fails the audit (non-zero exit).

Writes JSON plus a Markdown table, directly reusable in the T7b review.
"""
from __future__ import annotations

import argparse
import csv
import json
import re
import sys
from pathlib import Path

from lexicon_common import is_han, write_json

CATEGORY_RE = re.compile(r'^\* (\S.*?)\s*$')
COUNT_RE = re.compile(r'词条数量：\s*(\d+)')
FILE_RE = re.compile(r'THUOCL_([A-Za-z]+)\.txt')


def parse_readme(readme):
    declared = {}
    current = None
    for line in Path(readme).read_text(encoding='utf-8').splitlines():
        stripped = line.strip()
        if line.startswith('* ') and not line.startswith('\t'):
            current = {'name': stripped[2:].strip()}
            continue
        if current is None:
            continue
        count = COUNT_RE.search(stripped)
        if count:
            current['declared'] = int(count.group(1))
        file_match = FILE_RE.search(stripped)
        if file_match:
            current['file'] = file_match.group(1)
        if 'declared' in current and 'file' in current:
            declared[current['file']] = {'name': current['name'], 'declared': current['declared']}
            current = None
    return declared


def read_source_rows(path):
    rows = []
    blank = 0
    for number, line in enumerate(Path(path).read_text(encoding='utf-8-sig').splitlines(), 1):
        if not line.strip():
            blank += 1
            continue
        fields = line.split('\t')
        rows.append({'word': fields[0].strip(), 'rawDF': fields[1].strip() if len(fields) > 1 else '',
                     'line': number})
    return rows, blank


def audit(source, prepared):
    source = Path(source)
    prepared = Path(prepared)
    declared = parse_readme(source / 'README.md')
    records = [json.loads(line) for line in (prepared / 'source-records.jsonl').read_text(encoding='utf-8').splitlines() if line.strip()]
    unsupported = list(csv.DictReader((prepared / 'unsupported.tsv').read_text(encoding='utf-8-sig').splitlines(), delimiter='\t'))
    report = json.loads((prepared / 'report.json').read_text(encoding='utf-8'))

    rows = {}
    blanks = {}
    for path in sorted((source / 'data').glob('THUOCL_*.txt')):
        category = path.stem.removeprefix('THUOCL_')
        rows[category], blanks[category] = read_source_rows(path)
    missing = sorted(set(declared) - set(rows))
    extra = sorted(set(rows) - set(declared))

    entries = {category: 0 for category in rows}
    mixed = {category: 0 for category in rows}
    sources_of = {}
    for record in records:
        for origin in record.get('sources', []):
            category = origin.get('category')
            if category in entries:
                entries[category] += 1
                sources_of.setdefault(category, []).append(record['word'])
        if any(origin.get('category') in entries for origin in record.get('sources', [])):
            if not is_han(record['word']):
                for origin in record['sources']:
                    if origin.get('category') in mixed:
                        mixed[origin['category']] += 1
    unsupported_by_category = {}
    for row in unsupported:
        category = row.get('category')
        unsupported_by_category[category] = unsupported_by_category.get(category, 0) + 1

    table = []
    for category in sorted(rows):
        info = declared.get(category, {})
        actual = len(rows[category])
        declared_count = info.get('declared')
        table.append({
            'category': category,
            'name': info.get('name', category),
            'file': f'THUOCL_{category}.txt',
            'declared': declared_count,
            'actualRows': actual,
            'blankRows': blanks.get(category, 0),
            'recordsInFile': actual + blanks.get(category, 0),
            'matchesReadme': declared_count == actual + blanks.get(category, 0),
            'nativeEntries': entries.get(category, 0),
            'mixedWords': mixed.get(category, 0),
            'unsupportedRows': unsupported_by_category.get(category, 0),
            'sampleWords': [row['word'] for row in rows[category][:3]],
        })

    total_declared = sum(row['declared'] or 0 for row in table)
    total_actual = sum(row['actualRows'] for row in table)
    total_records = sum(row['recordsInFile'] for row in table)
    payload = {
        'upstream': 'https://github.com/thunlp/THUOCL',
        'revision': report.get('revision'),
        'categoriesDeclared': len(declared),
        'categoriesPresent': len(rows),
        'missingCategories': missing,
        'unexpectedCategories': extra,
        'totalDeclared': total_declared,
        'totalActualRows': total_actual,
        'totalRecordsInFiles': total_records,
        'blankRowsTotal': total_records - total_actual,
        'conversion': {key: report.get(key) for key in
                       ('sourceRows', 'nativeEntries', 'duplicateKeys', 'unsupportedRows',
                        'invalidDFRows', 'mixedWordEntries', 'mixedCustomPhraseEntries',
                        'nativeScore')},
        'table': table,
        'passed': not missing and not extra and total_declared == total_records
                  and report.get('sourceRows') == total_actual,
    }
    return payload


def render(payload):
    lines = ['## THUOCL 全量核对表', '',
             f'上游：{payload["upstream"]} @ `{payload["revision"]}`，'
             f'声明 {payload["categoriesDeclared"]} 类、实际 {payload["categoriesPresent"]} 类。', '',
             '| 分类 | 文件 | README 声明 | 数据行 | 空行 | 一致 | 可注音条目（含混合词） | 混合词 | 不支持 | 样例 |',
             '|---|---|---:|---:|---:|:--:|---:|---:|---:|---|']
    for row in payload['table']:
        sample = '、'.join(row['sampleWords'])
        lines.append(f'| {row["name"]} | {row["file"]} | {row["declared"]} | {row["actualRows"]} | '
                     f'{row["blankRows"]} | {"✓" if row["matchesReadme"] else "✗"} | '
                     f'{row["nativeEntries"]} | {row["mixedWords"]} | {row["unsupportedRows"]} | {sample} |')
    conversion = payload['conversion']
    lines += ['', f'合计：声明 {payload["totalDeclared"]} 行，文件记录 {payload["totalRecordsInFiles"]} 行'
                  f'（其中空行 {payload["blankRowsTotal"]}），数据行 {payload["totalActualRows"]}；'
                  f'转换后原生词条 {conversion["nativeEntries"]}，混合词 {conversion["mixedWordEntries"]}，'
                  f'不支持 {conversion["unsupportedRows"]}，重复键 {conversion["duplicateKeys"]}。',
              '', '缺失分类：' + ('无' if not payload['missingCategories'] else '、'.join(payload['missingCategories'])),
              '多出分类：' + ('无' if not payload['unexpectedCategories'] else '、'.join(payload['unexpectedCategories'])),
              f'结论：{"通过" if payload["passed"] else "不通过"}']
    return '\n'.join(lines) + '\n'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source', type=Path, required=True, help='upstream thuocl-source root')
    parser.add_argument('--prepared', type=Path, required=True, help='prepare_thuocl.py output dir')
    parser.add_argument('--output-json', type=Path, required=True)
    parser.add_argument('--output-md', type=Path)
    args = parser.parse_args()
    payload = audit(args.source, args.prepared)
    write_json(args.output_json, payload)
    if args.output_md:
        args.output_md.parent.mkdir(parents=True, exist_ok=True)
        args.output_md.write_text(render(payload), encoding='utf-8')
    print(render(payload))
    sys.exit(0 if payload['passed'] else 1)


if __name__ == '__main__':
    main()
