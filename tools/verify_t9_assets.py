#!/usr/bin/env python3
"""Verify the shipped T9 data files against the accepted user cases.

Stdlib only. Run from any directory:

    python tools/verify_t9_assets.py

Exit code 0 means every case resolves and every table is well formed.
"""
from __future__ import annotations

import struct
import sys
import zlib
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "app" / "src" / "main" / "assets"

INDEX_PATH = ASSETS / "usr/share/fcitx5/pinyin/t9-index.txt"
FULL_PATH = ASSETS / "usr/share/fcitx5/pinyin/t9-full.txt"
T9A_PATH = ASSETS / "usr/share/fcitx5/pinyin/t9-all.t9a"
IDX_PATH = ASSETS / "usr/share/fcitx5/pinyin/t9-all.idx"
ABBREV_PATH = ASSETS / "ninekey/t9-abbrev.tsv"
EMOJI_PATH = ASSETS / "ninekey/t9-emoji.tsv"

MIN_INDEX_BYTES = 2_000_000
MIN_FULL_BYTES = 1_000_000

# (digits, expected words, human label)
CASES = [
    ("57", ("沮丧", "两球"), "js"),
    ("2295", ("蚌埠住了", "绷不住了"), "bbzl"),
    ("794", ("寿喜锅",), "sxg"),
    ("5342", ("量大管饱",), "ldgb"),
    ("5328539", ("可不可以",), "kebukey / kbky"),
    ("97", ("战双",), "js 另一种候选"),
    ("5259", ("可不可以",), "kbky 简化键"),
    ("53543", ("克尔凯郭尔",), "ldgb 以外的专名"),
    ("458", ("海伦汀",), "专名"),
    ("2259", ("保持联系",), "bbzl 短语"),
    ("75", ("🤔",), "sk"),
]

# (bucket prefix, digits, expected words, label) checked inside the shipped
# whole-dictionary binary; 4+ syllable phrases live only in t9-all.t9a.
T9A_CASES = [
    ("98", "989426448586", ("豫章故郡",), "yuzhanggujun 长词（仅 .t9a）"),
]

# 频率序回归：常用词必须落在同键桶首。log10 概率越接近 0 越常见，桶内应按
# 分数降序而不是汉字码点升序；方向写反时 微信/终于 曾分别掉到 #10/#23。
# (digits, word, table, top_n, label)
RANK_CASES = [
    ("934946", "微信", "t9a", 3, "weixin"),
    ("934946", "微信", "t9-full", 3, "weixin"),
    ("9466498", "终于", "t9a", 3, "zhongyu"),
    ("9466498", "终于", "t9-full", 3, "zhongyu"),
    # 真机反馈的九键词库缺口（lead m01852）：整词、误拼码与常用词排序。
    ("924426743663", "在干什么", "t9a", 3, "zaiganshenme"),
    ("924426743663", "在干什么", "t9-full", 3, "zaiganshenme"),
    ("42694645426", "高行健", "t9a", 3, "gaoxingjian"),
    ("42694645426", "高行健", "t9-full", 3, "gaoxingjian"),
    ("426946645426", "高行健", "t9a", 3, "gaoxinngjian"),
    ("426946645426", "高行健", "t9-full", 3, "gaoxinngjian"),
    ("6364636432", "萌萌哒", "t9a", 3, "mengmengda"),
    ("6364636432", "萌萌哒", "t9-full", 3, "mengmengda"),
    ("937443853", "也是服了", "t9a", 3, "yeshifule"),
    ("937443853", "也是服了", "t9-full", 3, "yeshifule"),
    ("9898", "无语", "t9a", 3, "wuyu"),
    ("9898", "无语", "t9-full", 3, "wuyu"),
    ("944826", "喜欢", "t9a", 3, "xihuan"),
    ("944826", "喜欢", "t9-full", 3, "xihuan"),
    ("329898", "大无语", "t9a", 3, "dawuyu"),
    ("329898", "大无语", "t9-full", 3, "dawuyu"),
]

# 随机低分词抽样的频率序回归（阈值型；语料缺失时跳过）。单键上限 32 席，
# 同键竞争词数量又各不相同，随机 score<=-4.5 词不可能全部进前 3，所以断言
# 的是「序整体仍跟随频率」：存在率与存在者的前 10 占比，阈值留在实测值下面。
SAMPLE_SEED = 20261125
SAMPLE_SIZE = 50
SAMPLE_MAX_SCORE = -4.5
SAMPLE_MIN_PRESENT = 20        # >=40%；改动前实测 22/50
SAMPLE_MIN_TOP10_SHARE = 0.8   # 改动前实测 19/22 = 86%
SAMPLE_MAX_RANK = 32           # 单键上限；超出说明合并/截断坏了
SAMPLE_CORPUS = ROOT.parent / "work" / "t9-corpus6.txt"


def parse_equals(path: Path):
    table = {}
    errors = []
    for lineno, raw in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        if "=" not in line:
            errors.append(f"{path.name}:{lineno}: expected key=value")
            continue
        key, value = line.split("=", 1)
        if not key or not all("2" <= c <= "9" for c in key):
            errors.append(f"{path.name}:{lineno}: invalid key {key!r}")
            continue
        words = [w for w in value.split("|") if w]
        if not words:
            errors.append(f"{path.name}:{lineno}: empty value")
            continue
        if key in table:
            errors.append(f"{path.name}:{lineno}: duplicate key {key}")
            continue
        table[key] = words
    return table, errors


def parse_tsv(path: Path):
    table = {}
    errors = []
    for lineno, raw in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        if "\t" not in line:
            errors.append(f"{path.name}:{lineno}: expected key<TAB>value")
            continue
        key, value = line.split("\t", 1)
        value = value.strip()
        if not key or not all("2" <= c <= "9" for c in key):
            errors.append(f"{path.name}:{lineno}: invalid key {key!r}")
            continue
        if not value:
            errors.append(f"{path.name}:{lineno}: empty value")
            continue
        if key in table:
            errors.append(f"{path.name}:{lineno}: duplicate key {key}")
            continue
        table[key] = value
    return table, errors


def resolve(digits, index, full, abbrev, emoji):
    exact = []
    exact.extend(index.get(digits, ()))
    exact.extend(full.get(digits, ()))
    if digits in abbrev:
        exact.append(abbrev[digits])
    if digits in emoji:
        exact.append(emoji[digits])
    exact = list(dict.fromkeys(exact))
    if exact:
        return exact
    if len(digits) < 4:
        return []
    prefix = []
    for key, words in full.items():
        if key.startswith(digits):
            prefix.extend(words)
    return list(dict.fromkeys(prefix))


DIGITS = {}
for _letters, _digit in (
    ("abc", "2"), ("def", "3"), ("ghi", "4"), ("jkl", "5"),
    ("mno", "6"), ("pqrs", "7"), ("tuv", "8"), ("wxyz", "9"),
):
    for _ch in _letters:
        DIGITS[_ch] = _digit

INDEX_MAX_PER_KEY = 32
FULL_MAX_PER_KEY = 32
MIN_INDEX_KEYS = 50_000
MIN_FULL_KEYS = 25_000


def digits_for(text: str) -> str:
    return "".join(DIGITS.get(ch, "") for ch in text)


def load_curated_aliases():
    """Extra full-table keys pinned by t9_curated.tsv column 4.

    Curated extras may be arbitrary 2-9 digit keys (e.g. 阿德利 under the
    user-typed 233354, whose canonical code is 23354), so the key == digits
    rule below deliberately exempts exactly those explicit pins.
    """
    path = Path(__file__).resolve().parent / "t9_curated.tsv"
    aliases = set()
    if not path.exists():
        return aliases
    with path.open("r", encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) < 4:
                continue
            word = parts[0].strip()
            for key in parts[3].split(","):
                key = key.strip()
                if key and all("2" <= c <= "9" for c in key):
                    aliases.add((word, key))
    return aliases


CURATED_ALIASES = load_curated_aliases()


def validate_deep(index, full):
    """A-level structural checks shared by CI and the JVM coverage test."""
    errors = []
    for key, words in index.items():
        if not key or not all("2" <= c <= "9" for c in key):
            errors.append(f"index: invalid key {key!r}")
        if len(words) > INDEX_MAX_PER_KEY:
            errors.append(f"index {key}: {len(words)} words > {INDEX_MAX_PER_KEY}")
        if len(set(words)) != len(words):
            errors.append(f"index {key}: duplicate words")
        for word in words:
            if not word:
                errors.append(f"index {key}: empty word")
    for key, entries in full.items():
        if not key or not all("2" <= c <= "9" for c in key):
            errors.append(f"full: invalid key {key!r}")
        word_count = len(entries) // 2
        if word_count > FULL_MAX_PER_KEY:
            errors.append(f"full {key}: {word_count} words > {FULL_MAX_PER_KEY}")
        pair_sigs = []
        for index in range(0, len(entries) - 1, 2):
            pair_sigs.append(entries[index] + "\0" + entries[index + 1])
        if len(set(pair_sigs)) != len(pair_sigs):
            errors.append(f"full {key}: duplicate word/pinyin pairs")
        words = []
        if len(entries) % 2 != 0:
            errors.append(f"full {key}: odd token count (word/pinyin pairs expected)")
        for index in range(0, len(entries) - 1, 2):
            word, pinyin = entries[index], entries[index + 1]
            if "|" in pinyin:
                errors.append(f"full {key}: expected pinyin at slot {index + 1}, got {pinyin!r}")
                continue
            words.append(word)
            if not word:
                errors.append(f"full {key}: empty word")
            syllables = [s for s in pinyin.split("'") if s]
            if not syllables or not all(c.isalpha() and c.islower() for s in syllables for c in s):
                errors.append(f"full {key}: bad pinyin {pinyin!r}")
                continue
            expected = digits_for(pinyin.replace("'", ""))
            if expected != key and (word, key) not in CURATED_ALIASES:
                # Curated extra keys may be strict prefixes (incomplete runs) or
                # arbitrary legacy pins (see load_curated_aliases); everything else
                # must satisfy key == digits(pinyin).
                if not (len(key) >= 6 and expected.startswith(key)):
                    errors.append(f"full {key}: key != digits(pinyin={pinyin})")
        if len(set(words)) != len(words):
            errors.append(f"full {key}: duplicate words")
    return errors


def abbrev_stats(index, full, abbrev):
    long_keys = [k for k in abbrev if len(k) >= 6]
    hit = [k for k in long_keys if k in index or k in full or abbrev.get(k)]
    return len(long_keys), len(hit)


def descriptor_report(assets: Path, update: bool) -> bool:
    import hashlib, json
    path = assets / "descriptor.json"
    if not path.is_file():
        print("descriptor.json missing")
        return False
    desc = json.loads(path.read_text(encoding="utf-8"))
    problems = []
    want = {}
    for rel, digest in desc.get("files", {}).items():
        target = assets / rel
        if target.is_dir():
            # DataDescriptorPlugin records directories with an empty digest and
            # still includes them in the root hash; skipping them here produced a
            # spurious root mismatch.
            want[rel] = ""
            continue
        if not target.is_file():
            problems.append(f"descriptor: missing file {rel}")
            continue
        actual = hashlib.sha256(target.read_bytes()).hexdigest()
        want[rel] = actual
        if not update and actual != digest:
            problems.append(f"descriptor: sha mismatch {rel}")
    merged = dict(want)
    merged.update(desc.get("symlinks") or {})
    root = hashlib.sha256(", ".join(k + v for k, v in sorted(merged.items())).encode()).hexdigest()
    if update:
        desc["files"] = want
        desc["sha256"] = root
        path.write_text(json.dumps(desc, ensure_ascii=False, indent=4) + "\n", encoding="utf-8")
        print(f"descriptor updated: root sha256={root}")
        return True
    if root != desc.get("sha256"):
        problems.append(f"descriptor: root sha mismatch (have {desc.get('sha256')}, want {root})")
    for item in problems:
        print(" ", item)
    return not problems


def stats(path: Path):
    if not path.is_file():
        return "missing"
    data = path.read_bytes()
    try:
        lines = sum(1 for _ in path.read_text(encoding="utf-8").splitlines())
    except UnicodeDecodeError:
        return f"{len(data):,} B, binary"
    return f"{len(data):,} B, {lines:,} lines"


def read_t9a_index(path: Path):
    """Parse t9-all.idx v2 into (metadata, {prefix: (offset, length, lines)})."""
    meta = {}
    buckets = {}
    errors = []
    for lineno, raw in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        if line.startswith("bucket="):
            fields = {}
            for part in line.split():
                if "=" in part:
                    key, value = part.split("=", 1)
                    fields[key] = value
            try:
                prefix = fields["bucket"]
                entry = (int(fields["offset"]), int(fields["length"]), int(fields["lines"]))
            except (KeyError, ValueError):
                errors.append(f"{path.name}:{lineno}: bad bucket line")
                continue
            if prefix in buckets:
                errors.append(f"{path.name}:{lineno}: duplicate bucket {prefix}")
                continue
            buckets[prefix] = entry
        elif "=" in line:
            key, value = line.split("=", 1)
            meta[key] = value
    return meta, buckets, errors


def _bit_read(buf: bytes, bit: int, width: int):
    value = 0
    for _ in range(width):
        byte = buf[bit >> 3] if (bit >> 3) < len(buf) else 0
        value = (value << 1) | ((byte >> (7 - (bit & 7))) & 1)
        bit += 1
    return value, bit


def _varint(buf: bytes, pos: int):
    value = 0
    shift = 0
    while True:
        byte = buf[pos]
        pos += 1
        value |= (byte & 0x7F) << shift
        if not byte & 0x80:
            return value, pos
        shift += 7
        if shift > 35:
            raise ValueError("varint too long")


def decode_t9a_bucket(blob: bytes):
    """Decode one shard of t9-all.t9a into ({digits: (start, count)}, words).

    Mirrors tools/pack_t9_all.mjs decode(): little-endian header, optional raw
    deflate sections, front-coded digit keys and a code-point word pool.
    """
    if len(blob) < 32 or blob[:4] != b"T9A1":
        raise ValueError("bad t9a header")
    version, flags, key_count, word_count, key_stored, pool_stored, key_raw, pool_raw = struct.unpack_from(
        "<HHIIIIII", blob, 4
    )
    if version not in (1, 2, 3):
        raise ValueError(f"unsupported t9a version {version}")
    if flags & (1 << 2):
        raise ValueError("pinyin section not expected in t9a")
    if 32 + key_stored + pool_stored != len(blob):
        raise ValueError("t9a sections do not fill the shard")

    def section(offset: int, stored: int, raw: int, deflated: bool) -> bytes:
        data = blob[offset:offset + stored]
        if not deflated:
            if len(data) != raw:
                raise ValueError("raw section size mismatch")
            return data
        out = zlib.decompress(data, -15)
        if len(out) != raw:
            raise ValueError("inflated section size mismatch")
        return out

    key_section = section(32, key_stored, key_raw, bool(flags & 1))
    pool_section = section(32 + key_stored, pool_stored, pool_raw, bool(flags & 2))

    entries = {}
    pos = 0
    previous_key = ""
    previous_first = 0
    for _ in range(key_count):
        common = key_section[pos]
        pos += 1
        suffix_len = key_section[pos]
        pos += 1
        digits = [previous_key[:common]]
        remaining = suffix_len
        while remaining > 0:
            packed = key_section[pos]
            pos += 1
            digits.append(str(packed >> 4))
            remaining -= 1
            if remaining > 0:
                digits.append(str(packed & 0x0F))
                remaining -= 1
        key = "".join(digits)
        delta, pos = _varint(key_section, pos)
        first = previous_first + delta
        count = key_section[pos]
        pos += 1
        entries[key] = (first, count)
        previous_key = key
        previous_first = first

    char_bits = pool_section[0]
    char_count = struct.unpack_from("<H", pool_section, 1)[0]
    chars = [struct.unpack_from("<I", pool_section, 3 + 4 * index)[0] for index in range(char_count)]
    lengths_at = 3 + 4 * char_count
    length_bits = 4 if version >= 3 else (3 if version == 2 else 2)
    lengths_bytes = (word_count * length_bits + 7) // 8
    bit = lengths_at * 8
    lengths = []
    for _ in range(word_count):
        value, bit = _bit_read(pool_section, bit, length_bits)
        lengths.append(value + 1)
    bit = (lengths_at + lengths_bytes) * 8
    words = []
    for length in lengths:
        code_points = []
        for _ in range(length):
            value, bit = _bit_read(pool_section, bit, char_bits)
            code_points.append(chars[value])
        words.append("".join(chr(cp) for cp in code_points))
    return entries, words


def key_of(pinyin: str) -> str:
    """九键键位：pinyin 去掉分隔符后逐字母映射到 2-9。"""
    return digits_for(pinyin.replace("'", "").replace(" ", ""))


def full_words(cells) -> list:
    """t9-full 的值是 word|pinyin|word|pinyin...，词在偶数下标。"""
    return list(cells[0::2])


def bucket_words_a(raw: bytes, buckets, digits: str) -> list:
    """从已 shipped 的 .t9a 里取出某键的候选词（保持端上顺序）。"""
    entry = buckets.get(digits[:2])
    if not entry:
        return []
    offset, length, _ = entry
    entries, words = decode_t9a_bucket(raw[offset:offset + length])
    span = entries.get(digits)
    if not span:
        return []
    start, count = span
    return words[start:start + count]


def check_rank_cases(raw: bytes, buckets, full) -> list:
    """具名频率序回归：常见词在 .t9a 与 t9-full 两张表里都要进前 3。"""
    errors = []
    for digits, word, table, top_n, label in RANK_CASES:
        if table == "t9a":
            words = bucket_words_a(raw, buckets, digits)
        else:
            words = full_words(full.get(digits, []))
        if word not in words:
            errors.append(f"rank: {word} ({label}) absent from {table} bucket {digits}")
            print(f"  FAIL {digits:<8} {table:<9} {word} absent")
            continue
        rank = words.index(word) + 1
        if rank > top_n:
            errors.append(
                f"rank: {word} ({label}) #{rank} in {table} bucket {digits} (want <= {top_n})")
            print(f"  FAIL {digits:<8} {table:<9} {word} #{rank}/{len(words)}")
        else:
            print(f"  PASS {digits:<8} {table:<9} {word} #{rank}/{len(words)}")
    return errors


def check_score_sample(full, corpus_path=SAMPLE_CORPUS, seed=SAMPLE_SEED) -> list:
    """随机低分词抽样的频率序回归。

    语料 ``<workspace>/work/t9-corpus6.txt`` 每行 ``词 拼'音' 分数``，分数是
    log10 概率（越接近 0 越常见）。抽样固定 seed，语料缺失时打印 SKIP 跳过，
    这样在没有训练语料的 CI 里仍然是通过的。
    """
    import random

    errors = []
    if not corpus_path.is_file():
        print(f"  SKIP score sample: {corpus_path} not found")
        return errors
    candidates = []
    with corpus_path.open("r", encoding="utf-8", errors="ignore") as handle:
        for line in handle:
            parts = line.split()
            if len(parts) < 3:
                continue
            word, pinyin = parts[0], parts[1]
            if len(word) != 2 or not all("\u4e00" <= ch <= "\u9fff" for ch in word):
                continue
            try:
                score = float(parts[2])
            except ValueError:
                continue
            if score <= SAMPLE_MAX_SCORE:
                candidates.append((word, key_of(pinyin)))
    if not candidates:
        print(f"  SKIP score sample: no two-char words with score <= {SAMPLE_MAX_SCORE}")
        return errors

    sample = random.Random(seed).sample(candidates, min(SAMPLE_SIZE, len(candidates)))
    ranks = []
    absent = []
    for word, key in sample:
        words = full_words(full.get(key, []))
        if word in words:
            ranks.append(words.index(word) + 1)
        else:
            absent.append(word)
    present = len(ranks)
    top3 = sum(1 for rank in ranks if rank <= 3)
    top10 = sum(1 for rank in ranks if rank <= 10)
    share = (top10 / present) if present else 0.0
    print(f"  sample {len(sample)} words (seed {seed}, score <= {SAMPLE_MAX_SCORE}, "
          f"candidates {len(candidates):,}): present {present}, absent {len(absent)}, "
          f"top3 {top3}, top10 {top10} ({share:.0%}), "
          f"max rank {max(ranks) if ranks else 0}")
    if present < SAMPLE_MIN_PRESENT:
        errors.append(
            f"sample: only {present}/{len(sample)} sampled low-score words reach t9-full "
            f"(>= {SAMPLE_MIN_PRESENT} expected)")
    if share < SAMPLE_MIN_TOP10_SHARE:
        errors.append(
            f"sample: only {share:.0%} of present words are within top 10 "
            f"(>= {SAMPLE_MIN_TOP10_SHARE:.0%} expected)")
    over = [rank for rank in ranks if rank > SAMPLE_MAX_RANK]
    if over:
        errors.append(f"sample: {len(over)} words ranked beyond {SAMPLE_MAX_RANK}: {over[:5]}")
    return errors


def check_t9a(raw: bytes, meta, buckets):
    """Structural idx/t9a checks plus the long-phrase reachability cases."""
    errors = []
    missing = []
    expected_offset = 0
    total_keys = 0
    total_words = 0
    for prefix, (offset, length, lines) in sorted(buckets.items(), key=lambda item: item[1][0]):
        if offset != expected_offset:
            errors.append(f"t9a: bucket {prefix} offset {offset} != {expected_offset}")
        if offset + length > len(raw):
            errors.append(f"t9a: bucket {prefix} runs past EOF")
            break
        blob = raw[offset:offset + length]
        if len(blob) < 32 or blob[:4] != b"T9A1":
            errors.append(f"t9a: bucket {prefix} has no T9A1 header")
        else:
            key_count, word_count = struct.unpack_from("<II", blob, 8)
            if key_count != lines:
                errors.append(f"t9a: bucket {prefix} header keys {key_count} != idx lines {lines}")
            total_keys += key_count
            total_words += word_count
        expected_offset += length
    if expected_offset != len(raw):
        errors.append(f"t9a: idx covers {expected_offset} B but container has {len(raw)} B")
    if meta.get("bytes") and meta["bytes"] != str(len(raw)):
        errors.append(f"t9a: idx bytes={meta['bytes']} but file is {len(raw)} B")

    for prefix, digits, expected, label in T9A_CASES:
        entry = buckets.get(prefix)
        if not entry:
            missing.append((digits, list(expected), f"{label}: no {prefix} shard"))
            continue
        offset, length, _ = entry
        try:
            entries, words = decode_t9a_bucket(raw[offset:offset + length])
        except ValueError as error:
            missing.append((digits, list(expected), f"{label}: {error}"))
            continue
        span = entries.get(digits)
        present = []
        if span:
            start, count = span
            present = words[start:start + count]
        absent = [word for word in expected if word not in present]
        if absent:
            missing.append((digits, absent, label))
        else:
            print(f"  PASS {digits:<12} {label:<22} {expected}")
    return errors, missing, total_keys, total_words


def main() -> int:
    import argparse
    ap = argparse.ArgumentParser()
    ap.add_argument("--update-descriptor", action="store_true")
    ap.add_argument("--skip-descriptor", action="store_true")
    args = ap.parse_args()

    files = [INDEX_PATH, FULL_PATH, T9A_PATH, IDX_PATH, ABBREV_PATH, EMOJI_PATH]
    missing_files = [str(p.relative_to(ROOT)) for p in files if not p.is_file()]
    if missing_files:
        print("MISSING FILES:")
        for name in missing_files:
            print("  -", name)
        return 1

    index, index_errors = parse_equals(INDEX_PATH)
    full, full_errors = parse_equals(FULL_PATH)
    abbrev, abbrev_errors = parse_tsv(ABBREV_PATH)
    emoji, emoji_errors = parse_tsv(EMOJI_PATH)
    errors = index_errors + full_errors + abbrev_errors + emoji_errors
    errors.extend(validate_deep(index, full))

    if INDEX_PATH.stat().st_size < MIN_INDEX_BYTES:
        errors.append(f"t9-index.txt smaller than {MIN_INDEX_BYTES:,} B")
    if FULL_PATH.stat().st_size < MIN_FULL_BYTES:
        errors.append(f"t9-full.txt smaller than {MIN_FULL_BYTES:,} B")
    if len(index) < MIN_INDEX_KEYS:
        errors.append(f"t9-index only {len(index)} keys (< {MIN_INDEX_KEYS})")
    if len(full) < MIN_FULL_KEYS:
        errors.append(f"t9-full only {len(full)} keys (< {MIN_FULL_KEYS})")

    print("FILES")
    for path in files:
        print(f"  {path.relative_to(ROOT)}: {stats(path)}")
    print(f"  index keys: {len(index):,}; full keys: {len(full):,}; "
          f"abbrev keys: {len(abbrev):,}; emoji keys: {len(emoji):,}")

    long_keys, long_hits = abbrev_stats(index, full, abbrev)
    print(f"  long abbrev (>=6 digits): {long_hits}/{long_keys} resolvable")

    print("\nT9A BINARY")
    meta, buckets, idx_errors = read_t9a_index(IDX_PATH)
    errors.extend(idx_errors)
    t9a_raw = T9A_PATH.read_bytes()
    t9a_errors, t9a_missing, t9a_keys, t9a_words = check_t9a(t9a_raw, meta, buckets)
    errors.extend(t9a_errors)
    print(f"  t9-all.t9a: {len(buckets)} buckets, {t9a_keys:,} keys, {t9a_words:,} words (idx v2)")
    print(f"  t9-all.idx: {len(buckets)} shard entries")

    print("\nCASES")
    missing_cases = []
    for digits, expected, label in CASES:
        resolved = resolve(digits, index, full, abbrev, emoji)
        absent = [word for word in expected if word not in resolved]
        if absent:
            missing_cases.append((digits, absent, label))
            print(f"  FAIL {digits:<8} {label:<18} absent={absent}")
        else:
            print(f"  PASS {digits:<8} {label:<18} {expected}")

    print("\nFREQUENCY ORDER")
    errors.extend(check_rank_cases(t9a_raw, buckets, full))
    errors.extend(check_score_sample(full))

    if t9a_missing:
        print("\nT9A CASES FAILED")
        for digits, absent, label in t9a_missing:
            print(f"  FAIL {digits:<12} {label}: absent={absent}")

    known = []
    if "5328539" not in index and "5328539" not in full:
        known.append("5328539 is prefix-only (resolved via 53285394)")
    if "97" not in index or "战双" not in index.get("97", ()):
        known.append("97=战双 comes from t9-abbrev.tsv, not t9-index.txt")
    if "458" not in index or "海伦汀" not in index.get("458", ()):
        known.append("458=海伦汀 comes from t9-abbrev.tsv, not t9-index.txt")
    if "2259" not in index or "保持联系" not in index.get("2259", ()):
        known.append("2259=保持联系 comes from t9-abbrev.tsv, not t9-index.txt")
    if "75" not in index or "🤔" not in index.get("75", ()):
        known.append("75=🤔 comes from t9-emoji.tsv, not t9-index.txt")

    if known:
        print("\nKNOWN ASSET GAPS (documented, not failures)")
        for item in known:
            print("  -", item)

    if errors:
        print("\nFORMAT ERRORS")
        for item in errors[:50]:
            print("  -", item)
        if len(errors) > 50:
            print(f"  ... and {len(errors) - 50} more")

    descriptor_ok = True
    if not args.skip_descriptor:
        print("\nDESCRIPTOR")
        descriptor_ok = descriptor_report(ASSETS, args.update_descriptor)

    if errors or missing_cases or t9a_missing or not descriptor_ok:
        print("\nRESULT: FAIL")
        return 1
    print("\nRESULT: PASS")
    return 0


if __name__ == "__main__":
    sys.exit(main())
