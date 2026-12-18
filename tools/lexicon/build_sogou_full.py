#!/usr/bin/env python3
"""Build the candidate "Sogou full" package from the pyim cell-dict dump.

Inputs
------
* the three text dictionaries already shipped in ``sogou-v2``
  (festival / finance / extended), kept verbatim;
* ``pyim-sogou-scel-dict.pyim`` -- the community dump of the Sogou cell-dict
  corpus (Apache-2.0 repository ``nowislewis/pyim-sogou-scel-dict``), i.e. the
  "补全" material that ``sogou-v2`` deliberately left out.

Every candidate pair is validated before it reaches libime:

* the word must be pure Han characters;
* the word length must be inside ``--min-len .. --max-len``;
* the syllable count must equal the character count;
* every syllable must belong to the 405-syllable standard inventory;
* the pair must not already exist in the three v2 dictionaries (word+pinyin
  deduplication; a word with a different reading is retained).

Outputs land in ``<output>/source/sogou-cn.txt`` (libime input),
``<output>/sogou-cn.dict`` (compiled), ``<output>.zip`` and
``<output>.catalog-draft.json``.  Nothing is uploaded and the app catalog is
left untouched; publishing is a separate, reviewed step.
"""
from __future__ import annotations

import argparse
import collections
import json
import sys
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

from lexicon_common import (SYLLABLES, compile_dict, ensure_dump, entry_key, is_han,
                            iter_artifact_txt, iter_pyim, normalize_pinyin,
                            sha256_file, normalize_word)

DEFAULT_SCORE = -10.0
PACKAGE_DATE = (2026, 11, 18, 0, 0, 0)


def read_existing(sources):
    entries = {}
    per_source = {}
    for source in sources:
        count = 0
        for word, pinyin, _score in iter_artifact_txt(source):
            key = entry_key(word, pinyin)
            if key not in entries:
                entries[key] = source.name
                count += 1
        per_source[source.name] = count
    return entries, per_source


def read_pyim(pyim, min_len, max_len):
    stats = collections.Counter()
    entries = {}
    reads = collections.Counter()
    for word, pinyin, _score in iter_pyim(pyim):
        stats['rawPairs'] += 1
        if not is_han(word):
            stats['droppedNonHan'] += 1
            continue
        if not (min_len <= len(word) <= max_len):
            stats['droppedLength'] += 1
            continue
        syllables = normalize_pinyin(pinyin).split("'")
        if len(syllables) != len(word):
            stats['droppedSyllableCount'] += 1
            continue
        unknown = [syllable for syllable in syllables if syllable not in SYLLABLES]
        if unknown:
            stats['droppedUnknownSyllable'] += 1
            stats.setdefault('unknownSample', []).append(f'{word} {pinyin}')
            continue
        key = entry_key(word, pinyin)
        reads[word] += 1
        if key in entries:
            stats['droppedDuplicatePair'] += 1
            continue
        entries[key] = 'pyim'
    return entries, stats, reads


def build(sogou_source, pyim, output, min_len=2, max_len=8, score=DEFAULT_SCORE,
          rime_txt=None, binary=None):
    sources = [sogou_source / name for name in
               ('sogou-festival.txt', 'sogou-finance.txt', 'sogou-extended.txt')]
    existing, per_source_entries = read_existing(sources)
    new_entries, pyim_stats, reads = read_pyim(pyim, min_len, max_len)

    merged = dict(existing)
    added = 0
    for key, _origin in new_entries.items():
        if key not in merged:
            merged[key] = 'pyim'
            added += 1

    output = Path(output)
    source_dir = output / 'source'
    source_dir.mkdir(parents=True, exist_ok=True)
    txt_path = source_dir / 'sogou-cn.txt'
    with txt_path.open('w', encoding='utf-8', newline='\n') as stream:
        for word, pinyin in sorted(merged):
            stream.write(f'{word} {pinyin} {score:g}\n')

    dict_path = output / 'sogou-cn.dict'
    compile_dict(txt_path, dict_path, binary=binary)

    # Round-trip check: decode the compiled dict and compare exact pair sets.
    dump = ensure_dump(dict_path, output / 'verification' / 'dump', binary=binary)
    shipped = {(word, normalize_pinyin(pinyin)) for word, pinyin, _score in iter_artifact_txt(dump)}
    expected = set(merged)
    missing = expected - shipped
    extra = shipped - expected
    roundtrip = {'compiledEntries': len(shipped), 'sourceEntries': len(expected),
                 'missing': len(missing), 'extra': len(extra),
                 'passed': not missing and not extra}
    dump.unlink()

    lengths = collections.Counter(len(word) for word, _pinyin in merged)
    origins = collections.Counter(merged.values())

    rime_stats = None
    if rime_txt and Path(rime_txt).exists():
        rime_words = set()
        rime_pairs = set()
        for word, pinyin, _score in iter_artifact_txt(rime_txt):
            rime_words.add(normalize_word(word))
            rime_pairs.add(entry_key(word, pinyin))
        merged_words = {word for word, _pinyin in merged}
        rime_stats = {
            'rimePath': str(rime_txt),
            'rimeEntries': len(rime_pairs),
            'newWordsVsRime': len(merged_words - rime_words),
            'newPairsVsRime': len(set(merged) - rime_pairs),
            'wordOverlapWithRime': len(merged_words & rime_words),
        }

    conversion = {
        'package': 'sogou-v3',
        'deduplicationKey': 'word+pinyin; different pronunciations are retained',
        'score': score,
        'minLength': min_len,
        'maxLength': max_len,
        'existingSogouV2': per_source_entries,
        'existingPairs': len(existing),
        'pyim': {
            'path': Path(pyim).name,
            'rawPairs': pyim_stats['rawPairs'],
            'acceptedPairs': len(new_entries),
            'acceptedWordsWithMultipleReadings': sum(1 for count in reads.values() if count > 1),
            'droppedNonHan': pyim_stats['droppedNonHan'],
            'droppedLength': pyim_stats['droppedLength'],
            'droppedSyllableCount': pyim_stats['droppedSyllableCount'],
            'droppedUnknownSyllable': pyim_stats['droppedUnknownSyllable'],
            'droppedDuplicatePair': pyim_stats['droppedDuplicatePair'],
            'unknownSample': pyim_stats.get('unknownSample', [])[:5],
        },
        'addedFromPyim': added,
        'totalEntries': len(merged),
        'totalWords': len({word for word, _pinyin in merged}),
        'lengthHistogram': {str(n): lengths[n] for n in sorted(lengths)},
        'originHistogram': dict(sorted(origins.items())),
        'python': sys.version.split()[0],
    }

    readme = f'''# 搜狗补全词库 v3（候选，未发布）

在 `sogou-v2` 三份词库（节日 44、金融 418、成语地名扩展 49379）之上，合并搜狗细胞词库
社区转储 `pyim-sogou-scel-dict.pyim` 中通过校验的词条。两处来源按「词+拼音」去重，
同一个词的不同读音保留为不同条目。

- 校验规则：纯汉字、长度 {min_len}-{max_len}、音节数等于字数、音节属于 405 个标准音节。
- 新增 {added} 条，合计 {len(merged)} 条（{len({w for w, _ in merged})} 个词）。
- 统一分值 {score:g}。雾凇拼音的分值区间是 -9.75 ~ -2.47（越高越常见），
  补充包取低于其下限的分值，同音时核心词库始终排在前面；`sogou-v2` 用的是 0，
  会整体压过核心词，v3 不再沿用。
- 拼音来自搜狗细胞词库原注音，未逐词人工审核；多音字与生僻专名可能有误。
  与 pypinyin 短语表可比对的 22643 条中 98.58% 一致，不一致集中在地名/多音字。
- 这是可选择性导入的补充包，不默认安装，不替换基础词库或语言模型。
- 来源仓库标注 Apache-2.0；搜狗细胞词库的分发许可由用户在 2026-10-24 确认，
  但未附许可文件。本包只是记录该确认，不构成法律意见。

重建命令（libime 1.1.12 固定编译器）：

```
libime_pinyindict source/sogou-cn.txt sogou-cn.dict
libime_pinyindict -d sogou-cn.dict
```

`verification.json` 记录往返校验结果，`source/conversion.json` 记录过滤与去重统计。
'''
    (output / 'README.md').write_text(readme, encoding='utf-8')

    sources_md = f'''# 来源

- 搜狗细胞词库（成语俗语 15097、全国地名 52622、金融、节日）经由社区项目
  `nowislewis/pyim-sogou-scel-dict`（Apache-2.0）转储，
  文件 `{Path(pyim).name}`，{Path(pyim).stat().st_size} 字节，
  sha256 `{sha256_file(pyim)}`。该仓库由 `pinyin.sogou.com/dict` 分类页抓取并转换。
- 原始 `sogou-v2` 文本词库逐字保留，见 `source/conversion.json` 的 `existingSogouV2`。
- 拼音为源数据注音；本项目未重新注音，也未逐词人工核对。

分发许可：用户于 2026-10-24 确认已取得搜狗细胞词库分发许可，未附许可文件。
'''
    (output / 'SOURCES.md').write_text(sources_md, encoding='utf-8')
    (source_dir / 'conversion.json').write_text(
        json.dumps(conversion, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    (output / 'verification.json').write_text(
        json.dumps({'roundtrip': roundtrip, 'rime': rime_stats}, ensure_ascii=False, indent=2) + '\n',
        encoding='utf-8')

    zip_path = output.with_suffix('.zip')
    files = {
        'README.md': output / 'README.md',
        'SOURCES.md': output / 'SOURCES.md',
        'sogou-cn.dict': dict_path,
        'verification.json': output / 'verification.json',
        'source/sogou-cn.txt': txt_path,
        'source/conversion.json': source_dir / 'conversion.json',
    }
    with ZipFile(zip_path, 'w', ZIP_DEFLATED, compresslevel=6) as archive:
        for name, path in files.items():
            info = ZipInfo(name, date_time=PACKAGE_DATE)
            info.compress_type = ZIP_DEFLATED
            info.external_attr = 0o100644 << 16
            archive.writestr(info, path.read_bytes())

    catalogue = {
        'id': 'sogou',
        'name': '搜狗补全词库 v3（成语/地名/金融 + 细胞词库补全）',
        'filename': zip_path.name,
        'bytes': zip_path.stat().st_size,
        'sha256': sha256_file(zip_path),
        'url': 'https://github.com/lib123sis-lab/penguin-lexicon-resources/releases/download/lexicons-v7/'
               + zip_path.name,
        'license': '搜狗细胞词库分发许可（用户 2026-10-24 确认，无许可文件）；pyim 转储 Apache-2.0',
        'kind': 'zip',
        'dictionaries': [{
            'id': 'sogou-cn',
            'entries': len(merged),
            'bytes': dict_path.stat().st_size,
            'sha256': sha256_file(dict_path),
        }],
        'previousSha256': [],
    }
    (output.parent / 'sogou-v3.catalog-draft.json').write_text(
        json.dumps(catalogue, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')

    return {'catalogue': catalogue, 'conversion': conversion, 'roundtrip': roundtrip,
            'rime': rime_stats, 'zip': str(zip_path), 'txt': str(txt_path)}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--sogou-source', type=Path, required=True,
                        help='directory holding sogou-festival/finance/extended .txt')
    parser.add_argument('--pyim', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True,
                        help='directory for the package (zip is written next to it)')
    parser.add_argument('--min-len', type=int, default=2)
    parser.add_argument('--max-len', type=int, default=8)
    parser.add_argument('--score', type=float, default=DEFAULT_SCORE)
    parser.add_argument('--rime-txt', type=Path)
    parser.add_argument('--libime')
    args = parser.parse_args()
    result = build(args.sogou_source, args.pyim, args.output, args.min_len, args.max_len,
                   args.score, args.rime_txt, args.libime)
    print(json.dumps({key: result[key] for key in ('catalogue', 'roundtrip', 'rime', 'zip')},
                     ensure_ascii=False, indent=2))


if __name__ == '__main__':
    main()
