#!/usr/bin/env python3
"""Shared helpers for the T7b lexicon review tooling.

Covers the pieces every script in this review needs: word/pinyin normalisation,
parsers for the three on-disk shapes we ship (our ``word pinyin score`` text,
the packaged libime dict, the games TSV), libime invocation (native or via WSL),
and the package manifest used by the overlap/dedupe reports.

The normalisation rule is deliberately strict: a word+pinyin pair is the same
entry only when the word string is identical and the pinyin is identical after
lower-casing, tone removal and joining syllables with a single apostrophe.
"""
from __future__ import annotations

import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path

HAN_RE = re.compile(r'^[\u3400-\u4dbf\u4e00-\u9fff\uf900-\ufaff]+$')
PINYIN_RE = re.compile(r"^[a-z]+(?:'[a-z]+)*$")
PINYIN_TRANSLATION = str.maketrans({
    'ü': 'v', 'ǖ': 'v', 'ǘ': 'v', 'ǚ': 'v', 'ǜ': 'v',
    'ń': 'n', 'ň': 'n', 'ǹ': 'n', 'ḿ': 'm', 'ê': 'e',
})

# 405 standard Mandarin syllables present in the Sogou cell-dict corpus.
# libime 1.1.12 compiles every one of them; keeping the whitelist explicit
# rejects scraped artefacts such as stray latin fragments.
SYLLABLES = frozenset("""
a ai an ang ao ba bai ban bang bao bei ben beng bi bian biao bie bin bing bo bu
ca cai can cang cao ce cen ceng cha chai chan chang chao che chen cheng chi chong
chou chu chua chuai chuan chuang chui chun chuo ci cong cou cu cuan cui cun cuo
da dai dan dang dao de dei deng di dia dian diao die ding diu dong dou du duan dui
dun duo e en er fa fan fang fei fen feng fo fou fu ga gai gan gang gao ge gei gen
geng gong gou gu gua guai guan guang gui gun guo ha hai han hang hao he hei hen
heng hong hou hu hua huai huan huang hui hun huo ji jia jian jiang jiao jie jin
jing jiong jiu ju juan jue jun ka kai kan kang kao ke ken keng kong kou ku kua
kuai kuan kuang kui kun kuo la lai lan lang lao le lei leng li lia lian liang liao
lie lin ling liu long lou lu luan lue lve lun luo lv ma mai man mang mao me mei men
meng mi mian miao mie min ming miu mo mou mu na nai nan nang nao ne nei nen neng
ni nian niang niao nie nin ning niu nong nou nu nuan nue nve nun nuo nv o ou pa pai
pan pang pao pei pen peng pi pian piao pie pin ping po pou pu qi qia qian qiang
qiao qie qin qing qiong qiu qu quan que qun ran rang rao re ren reng ri rong rou
ru ruan rui run ruo sa sai san sang sao se sen seng sha shai shan shang shao she
shei shen sheng shi shou shu shua shuai shuan shuang shui shun shuo si song sou
su suan sui sun suo ta tai tan tang tao te tei teng ti tian tiao tie ting tong
tou tu tuan tui tun tuo wa wai wan wang wei wen weng wo wu xi xia xian xiang
xiao xie xin xing xiong xiu xu xuan xue xun ya yan yang yao ye yi yin ying yo
yong you yu yuan yue yun za zai zan zang zao ze zei zen zeng zha zhai zhan zhang
zhao zhe zhen zheng zhi zhong zhou zhu zhua zhuai zhuan zhuang zhui zhun zhuo zi
zong zou zu zuan zui zun zuo
""".split())

TIERS = {
    'rime': 1, 'thuocl': 2, 'professional': 2, 'games': 3,
    'music': 3, 'hotwords': 3, 'dialect': 3, 'sogou-v2': 3, 'sogou-v3': 3,
    'zhwiki': 4, 'zhwikisource': 4, 'zhwiktionary': 4,
}

TIER_LABELS = {1: '核心（rime）', 2: '专业/百科', 3: '通用补充', 4: 'wiki 专名'}


def normalize_word(word):
    return word.strip()


def normalize_pinyin(pinyin):
    """Lower-case, drop tones, map ü/u: to v, and join syllables with ``'``.

    libime compiles ü-after-l/n as ``lve``/``nve`` regardless of how the source
    spells it (Sogou dumps use ``lue``/``nue``), so both are canonicalised to
    the libime spelling.
    """
    value = pinyin.strip().lower().translate(PINYIN_TRANSLATION).replace('u:', 'v')
    value = re.sub(r'\d', '', value)
    syllables = [part for part in re.split(r"[\s']+", value) if part]
    canonical = {'lue': 'lve', 'nue': 'nve'}
    return "'".join(canonical.get(part, part) for part in syllables)


def entry_key(word, pinyin):
    return normalize_word(word), normalize_pinyin(pinyin)


def is_han(word):
    return bool(HAN_RE.fullmatch(word))


def syllables_of(pinyin):
    return normalize_pinyin(pinyin).split("'")


def sha256_file(path):
    digest = hashlib.sha256()
    with open(path, 'rb') as stream:
        for chunk in iter(lambda: stream.read(1 << 20), b''):
            digest.update(chunk)
    return digest.hexdigest()


def stable_hash(text):
    """64-bit blake2b digest, used to keep multi-million-entry sets small."""
    return int.from_bytes(hashlib.blake2b(text.encode('utf-8'), digest_size=8).digest(), 'big')


# ---------------------------------------------------------------------------
# Parsers.  Every parser yields ``(word, pinyin, score)`` tuples.
# ---------------------------------------------------------------------------

def iter_artifact_txt(path):
    path = Path(path)
    with path.open(encoding='utf-8') as stream:
        for number, line in enumerate(stream, 1):
            line = line.rstrip('\n')
            if not line.strip():
                continue
            fields = line.split()
            if len(fields) < 2:
                raise ValueError(f'{path.name}:{number}: expected "word pinyin [score]"')
            score = float(fields[2]) if len(fields) > 2 else 0.0
            yield fields[0], fields[1], score


def iter_games_tsv(path):
    with Path(path).open(encoding='utf-8-sig') as stream:
        header = stream.readline().rstrip('\n').split('\t')
        index = {name: position for position, name in enumerate(header)}
        missing = {'word', 'pinyin'} - set(index)
        if missing:
            raise ValueError(f'{Path(path).name}: missing columns {sorted(missing)}')
        for number, line in enumerate(stream, 2):
            line = line.rstrip('\n')
            if not line.strip():
                continue
            fields = line.split('\t')
            yield fields[index['word']], fields[index['pinyin']], 0.0


def iter_pyim(path):
    """pyim cell-dict dump: ``pinyin-with-dashes word [word ...]``."""
    with Path(path).open(encoding='utf-8') as stream:
        for number, line in enumerate(stream, 1):
            line = line.rstrip('\n')
            if not line.strip() or line.startswith(';;'):
                continue
            fields = line.split()
            if len(fields) < 2:
                raise ValueError(f'{Path(path).name}:{number}: expected code + word')
            pinyin = fields[0].replace('-', "'")
            for word in fields[1:]:
                yield word, pinyin, 0.0


# ---------------------------------------------------------------------------
# libime
# ---------------------------------------------------------------------------

LIBIME_CANDIDATES = (
    '/usr/bin/libime_pinyindict',
    '/root/t9-native-20261022/prefix/bin/libime_pinyindict',
)


def find_libime(explicit=None):
    if explicit:
        return explicit
    env = os.environ.get('LIBIME_PINYINDICT')
    if env:
        return env
    for candidate in LIBIME_CANDIDATES:
        if os.path.exists(candidate):
            return candidate
    found = shutil.which('libime_pinyindict')
    if found:
        return found
    return None


def to_wsl_path(path):
    resolved = Path(path).resolve()
    drive = resolved.drive
    if not drive:
        return str(resolved).replace('\\', '/')
    parts = resolved.parts
    return '/mnt/' + parts[0].rstrip(':').lower() + '/' + '/'.join(parts[1:])


def run_libime(arguments, binary=None):
    binary = binary or find_libime()
    if os.name == 'nt':
        # The pinned compiler lives in WSL; convert paths and call through.
        if not binary:
            binary = '/usr/bin/libime_pinyindict'
        converted = [arg if arg.startswith('-') else to_wsl_path(arg) for arg in arguments]
        command = ['wsl.exe', '-e', binary] + converted
    else:
        if not binary:
            raise SystemExit('libime_pinyindict not found; set LIBIME_PINYINDICT or install libime')
        command = [binary] + [str(arg) for arg in arguments]
    result = subprocess.run(command, capture_output=True, text=True)
    if result.returncode != 0:
        raise RuntimeError(f'libime failed: {" ".join(command)}\n{result.stderr.strip()}')
    return result


def compile_dict(source, target, binary=None):
    Path(target).parent.mkdir(parents=True, exist_ok=True)
    run_libime([source, target], binary=binary)


def ensure_dump(dict_path, dump_dir, binary=None):
    """Decode a libime dict once and cache the text dump."""
    dict_path = Path(dict_path)
    dump_dir = Path(dump_dir)
    dump_dir.mkdir(parents=True, exist_ok=True)
    dump = dump_dir / (dict_path.name + '.txt')
    if dump.exists() and dump.stat().st_size > 0 and dump.stat().st_mtime >= dict_path.stat().st_mtime:
        return dump
    run_libime(['-d', dict_path, dump], binary=binary)
    return dump


# ---------------------------------------------------------------------------
# Package manifest
# ---------------------------------------------------------------------------

def default_packages(repo_root, t7_root=None, work_root=None, sogou_v3_txt=None):
    """Describe every lexicon package taking part in the overlap review."""
    repo_root = Path(repo_root)
    work_root = Path(work_root) if work_root else repo_root.parent
    t7_root = Path(t7_root) if t7_root else work_root / 'lexicon-t7'
    dl = work_root / 'dl-dicts'
    sogou_source = work_root / 'dictionary-resources-20261024' / 'sogou-v2' / 'package' / 'source'
    rime_txt = t7_root / 'modern-cn-v3.txt'
    packages = [
        dict(id='rime', label='雾凇拼音 modern-cn', tier=1,
             format='txt' if rime_txt.exists() else 'dict',
             path=rime_txt if rime_txt.exists() else t7_root / 'modern-cn-v3.dict'),
        dict(id='thuocl', label='THUOCL 中文', tier=2,
             format='txt', path=t7_root / 'incoming/thuocl-preview-v4/source/thuocl-cn.txt'),
        dict(id='professional', label='专业词汇', tier=2,
             format='txt', path=dl / 'professional-v1/source/professional-cn.txt'),
        dict(id='games', label='游戏词库', tier=3,
             format='games-tsv', path=dl / 'unified-games-v4/source/entries.tsv'),
        dict(id='music', label='音乐词库', tier=3,
             format='txt', path=dl / 'music-v1/source/music-cn.txt'),
        dict(id='hotwords', label='热词', tier=3,
             format='txt', path=dl / 'hotwords-v3/source/hotwords-cn.txt'),
        dict(id='dialect', label='方言词库', tier=3,
             format='txt', path=t7_root / 'incoming/dialect-v1/source/dialect-cn.txt'),
        dict(id='sogou-v2', label='搜狗精选 v2', tier=3, format='multi-txt',
             paths=[sogou_source / name for name in
                    ('sogou-festival.txt', 'sogou-finance.txt', 'sogou-extended.txt')]),
        dict(id='sogou-v3', label='搜狗补全 v3（候选）', tier=3, format='txt',
             path=Path(sogou_v3_txt) if sogou_v3_txt else t7_root / 'out/sogou-v3/source/sogou-cn.txt'),
        dict(id='zhwiki', label='中文维基百科专名', tier=4,
             format='dict', path=t7_root / 'incoming/zhwiki-20260416.dict'),
        dict(id='zhwikisource', label='中文维基文库', tier=4,
             format='dict', path=t7_root / 'incoming/zhwikisource-20260416.dict'),
        dict(id='zhwiktionary', label='中文维基词典', tier=4,
             format='dict', path=t7_root / 'incoming/zhwiktionary-20260416.dict'),
    ]
    for package in packages:
        paths = package.get('paths') or [package['path']]
        missing = [str(path) for path in paths if not Path(path).exists()]
        if missing:
            raise FileNotFoundError(f'{package["id"]}: missing {missing[0]}')
    return packages


def load_package(package, dump_dir, binary=None):
    """Yield ``(word, pinyin, score)`` for one package, decoding dicts as needed."""
    if package['format'] == 'txt':
        yield from iter_artifact_txt(package['path'])
    elif package['format'] == 'multi-txt':
        for path in package['paths']:
            yield from iter_artifact_txt(path)
    elif package['format'] == 'games-tsv':
        yield from iter_games_tsv(package['path'])
    elif package['format'] == 'dict':
        yield from iter_artifact_txt(ensure_dump(package['path'], dump_dir, binary))
    else:
        raise ValueError(f'{package["id"]}: unknown format {package["format"]!r}')


def write_json(path, payload):
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')


if __name__ == '__main__':
    print(json.dumps({'syllables': len(SYLLABLES), 'packages': [p['id'] for p in default_packages(
        Path(__file__).resolve().parents[2])]}, ensure_ascii=False, indent=2))
