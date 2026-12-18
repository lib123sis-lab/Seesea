#!/usr/bin/env python3
"""Package the native-tested Chinese subset, retaining all original THUOCL data."""
import argparse
import hashlib
import json
from pathlib import Path
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED
from prepare_thuocl import CATEGORIES, REVISION

def package(source, prepared, output):
    report = json.loads((prepared/'report.json').read_text(encoding='utf-8'))
    native = json.loads((prepared/'native-roundtrip.json').read_text(encoding='utf-8'))
    ranks = json.loads((prepared/'ranking.json').read_text(encoding='utf-8'))
    assert native['passed'] and native['compiledEntries'] == report['nativeEntries']
    assert ranks['nativeScore'] == report['nativeScore'] == -3 and not ranks['dailyRegressions']
    files = {'thuocl-cn.dict': prepared/'thuocl-cn.dict',
             'source/thuocl-cn.txt': prepared/'thuocl-cn.txt',
             'source/source-records.jsonl': prepared/'source-records.jsonl',
             'source/unsupported.tsv': prepared/'unsupported.tsv',
             'source/conversion.json': prepared/'report.json',
             'verification/native-roundtrip.json': prepared/'native-roundtrip.json',
             'verification/ranking.json': prepared/'ranking.json',
             'LICENSE-THUOCL-MIT.txt': source/'LICENSE', 'source/upstream/README.md': source/'README.md'}
    files.update({f'source/upstream/data/THUOCL_{category}.txt': source/'data'/f'THUOCL_{category}.txt'
                  for category in CATEGORIES})
    note = f'''# THUOCL 中文试用包

来源：清华大学自然语言处理与社会人文计算实验室 THUOCL。
https://github.com/thunlp/THUOCL/tree/{REVISION}
保留上游MIT版权和许可；原始11分类及原DF完整随包保存。

原始记录{report['sourceRows']}条，中文原生词条{report['nativeEntries']}条，
重复词语+拼音合并{report['duplicateKeys']}条，{report['unsupportedRows']}条混合/不支持条目
留在source/unsupported.tsv，尚未接入，不能称全量支持。
拼音由pypinyin 0.55.0按词推断，未逐词人工审核，专名和多音字可能有误；
这是可选择导入并编辑的试用补充包，不默认安装，不替换基础词库或语言模型。
原DF不是输入法词频；不直接写入词频。统一补充分值-3来自本轮对照实验，
197日常样本无名次退化，110分类样本104项在前20。均为主机结果，不代表真机验收。

source/thuocl-cn.txt为原生转换输入，可用固定libime 1.1.12的
libime_pinyindict source/thuocl-cn.txt thuocl-cn.dict重建。
本项目转换工具tools/lexicon/prepare_thuocl.py与package_thuocl.py记录处理规则；
词库不包含应用代码、模型、美术或个人数据。
'''
    output.parent.mkdir(parents=True, exist_ok=True)
    with ZipFile(output, 'w', ZIP_DEFLATED, compresslevel=6) as archive:
        for name, content in [('README.md', note.encode('utf-8'))] + [(name, path.read_bytes()) for name, path in files.items()]:
            info = ZipInfo(name, date_time=(2026, 10, 23, 0, 0, 0))
            info.compress_type = ZIP_DEFLATED
            info.external_attr = 0o100644 << 16
            archive.writestr(info, content)
    return {'id': 'thuocl', 'name': 'THUOCL 中文试用包', 'filename': output.name,
            'bytes': output.stat().st_size, 'sha256': hashlib.sha256(output.read_bytes()).hexdigest(),
            'license': 'MIT', 'upstreamRevision': REVISION, 'entries': report['nativeEntries'],
            'unsupportedRows': report['unsupportedRows'], 'pronunciation': 'machine-inferred', 'defaultEnabled': False}

if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('source', 'prepared', 'output'):
        parser.add_argument('--'+name, type=Path, required=True)
    args = parser.parse_args()
    print(json.dumps(package(args.source, args.prepared, args.output), ensure_ascii=False, indent=2))
