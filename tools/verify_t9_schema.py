#!/usr/bin/env python3
"""Standalone schema verifier for the ninekey t9-all assets.

Checks, in one pass:

  * t9-all.idx v2 header: version line, file=, bytes=, sha256=, optional
    source= / sourceSha256= (basename only, absolute paths are rejected).
  * bucket table: 49 entries, two-digit prefixes in ascending order, byte ranges
    contiguous from 0 and covering the container exactly.
  * every bucket body: T9A1 header (version, flags, key/word counts), both
    sections inflate to their declared raw sizes, the key table decodes with
    the declared keyCount, keys carry the bucket prefix and ascend strictly,
    word counts per key stay within capacityPerKey, and every word length in
    the pool stays within wordMaxLen.
  * a rotation of buckets (--word-samples, default 4) is fully decoded to text,
    so the code-point pool and word reconstruction are exercised as well.
  * the asset schema contract (usr/share/fcitx5/pinyin/descriptor.json):
    formatVersion / capacityPerKey / wordMaxLen / curatedCount == curated TSV
    unique word count.
  * the root asset descriptor (descriptor.json): sha256 of t9-all.t9a and
    t9-all.idx, the t9aSha field, and the recomputed root hash.

The same verifier is meant to be reused by a key-pack importer: point --root at
the directory that contains `usr/share/fcitx5/pinyin/` (an unpacked assets tree)
and pass --source-txt when the pack ships its source text.

Usage:
  python tools/verify_t9_schema.py
  python tools/verify_t9_schema.py --json
  python tools/verify_t9_schema.py --root /path/to/unpacked --quiet

Exit code 0 only when every check passes. No third-party dependencies.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import struct
import sys
import zlib
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
DEFAULT_ASSETS = ROOT / "app" / "src" / "main" / "assets"
PINYIN_REL = Path("usr/share/fcitx5/pinyin")

HEADER = "#t9-all-idx v2"
EXPECTED_BUCKETS = 50
EXPECTED_KEYS = 2147441
EXPECTED_WORDS = 2655810
CAPACITY_PER_KEY = 40
WORD_MAX_LEN = 10
DIGITS_RE = re.compile(r"^[2-9]{2,}$")
PREFIX_RE = re.compile(r"^[2-9]{2}$")
SHA_RE = re.compile(r"^[0-9a-f]{64}$")


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def parse_idx(path: Path):
    """Return (meta, buckets, errors); buckets keep file order."""
    errors: list[str] = []
    try:
        lines = path.read_text(encoding="utf-8").splitlines()
    except OSError as error:
        return {}, [], [f"t9-all.idx: cannot read: {error}"]
    if not lines or lines[0].strip() != HEADER:
        errors.append(f"t9-all.idx: unexpected header {lines[0] if lines else '<empty>'!r}")
    meta: dict[str, str] = {}
    buckets: list[dict] = []
    seen: set[str] = set()
    for lineno, raw in enumerate(lines[1:], 2):
        line = raw.strip()
        if not line:
            continue
        if line.startswith("bucket="):
            fields = {}
            for part in line.split():
                if "=" in part:
                    key, value = part.split("=", 1)
                    fields[key] = value
            try:
                prefix = fields["bucket"]
                entry = {
                    "prefix": prefix,
                    "offset": int(fields["offset"]),
                    "length": int(fields["length"]),
                    "lines": int(fields["lines"]),
                }
            except (KeyError, ValueError):
                errors.append(f"t9-all.idx:{lineno}: bad bucket line {line!r}")
                continue
            if prefix in seen:
                errors.append(f"t9-all.idx:{lineno}: duplicate bucket {prefix}")
                continue
            seen.add(prefix)
            buckets.append(entry)
        elif "=" in line:
            key, value = line.split("=", 1)
            meta[key] = value
        else:
            errors.append(f"t9-all.idx:{lineno}: cannot parse line {line!r}")
    return meta, buckets, errors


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


def _bit_read(buf: bytes, bit: int, width: int):
    value = 0
    for _ in range(width):
        index = bit >> 3
        byte = buf[index] if index < len(buf) else 0
        value = (value << 1) | ((byte >> (7 - (bit & 7))) & 1)
        bit += 1
    return value, bit


def read_shard(blob: bytes):
    """Split a shard into header fields and the inflated key/pool sections."""
    if len(blob) < 32 or blob[:4] != b"T9A1":
        raise ValueError("missing T9A1 header")
    version, flags, key_count, word_count, key_stored, pool_stored, key_raw, pool_raw = struct.unpack_from(
        "<HHIIIIII", blob, 4
    )
    if version not in (1, 2, 3):
        raise ValueError(f"unsupported version {version}")
    if flags & (1 << 2):
        raise ValueError("pinyin section must not be present")
    if 32 + key_stored + pool_stored != len(blob):
        raise ValueError("sections do not fill the shard")

    def section(offset: int, stored: int, raw: int, deflated: bool) -> bytes:
        data = blob[offset : offset + stored]
        if not deflated:
            if len(data) != raw:
                raise ValueError("raw section size mismatch")
            return data
        out = zlib.decompress(data, -15)
        if len(out) != raw:
            raise ValueError("inflated section size mismatch")
        return out

    keys = section(32, key_stored, key_raw, bool(flags & 1))
    pool = section(32 + key_stored, pool_stored, pool_raw, bool(flags & 2))
    return {
        "version": version,
        "flags": flags,
        "key_count": key_count,
        "word_count": word_count,
        "keys": keys,
        "pool": pool,
    }


def decode_keys(key_section: bytes, key_count: int):
    """Decode the front-coded key table into [(digits, count)] in file order."""
    records = []
    pos = 0
    previous_key = ""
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
        _, pos = _varint(key_section, pos)
        count = key_section[pos]
        pos += 1
        records.append((key, count))
        previous_key = key
    return records, pos


def pool_summary(pool: bytes, version: int, word_count: int):
    """Validate the pool header and per-word lengths; return statistics."""
    char_bits = pool[0]
    char_count = struct.unpack_from("<H", pool, 1)[0]
    if not 1 <= char_bits <= 21:
        raise ValueError(f"charBits {char_bits} out of range")
    if char_count == 0:
        raise ValueError("empty character table")
    codepoints = [struct.unpack_from("<I", pool, 3 + 4 * index)[0] for index in range(char_count)]
    if codepoints != sorted(codepoints):
        raise ValueError("character table is not sorted")
    if len(set(codepoints)) != char_count:
        raise ValueError("duplicate code point in character table")
    length_bits = 4 if version >= 3 else (3 if version == 2 else 2)
    lengths_at = 3 + 4 * char_count
    lengths_bytes = (word_count * length_bits + 7) // 8
    if lengths_at + lengths_bytes > len(pool):
        raise ValueError("word lengths run past the pool section")
    longest = 0
    bit = lengths_at * 8
    for _ in range(word_count):
        value, bit = _bit_read(pool, bit, length_bits)
        length = value + 1
        if not 1 <= length <= WORD_MAX_LEN:
            raise ValueError(f"word length {length} out of 1..{WORD_MAX_LEN}")
        longest = max(longest, length)
    return {"charBits": char_bits, "chars": char_count, "longest": longest}


def full_decode(blob: bytes):
    """Decode one bucket through the shared decoder (keys + text)."""
    from verify_t9_assets import decode_t9a_bucket

    return decode_t9a_bucket(blob)


def check_container(t9a: Path, idx: Path, source_txt: Path | None, samples: int, expect_keys: int):
    errors: list[str] = []
    info: dict = {}

    try:
        raw = t9a.read_bytes()
    except OSError as error:
        return [f"t9-all.t9a: cannot read: {error}"], {}

    meta, buckets, idx_errors = parse_idx(idx)
    errors.extend(idx_errors)

    actual_sha = sha256_bytes(raw)
    info["t9a"] = {"bytes": len(raw), "sha256": actual_sha, "buckets": len(buckets)}
    info["buckets"] = len(buckets)

    header_sha = meta.get("sha256", "")
    if header_sha != actual_sha:
        errors.append(f"t9-all.idx: sha256 {header_sha[:12] or '<missing>'}… != t9a {actual_sha[:12]}…")
    declared_bytes = meta.get("bytes")
    if declared_bytes is None or not declared_bytes.isdigit():
        errors.append(f"t9-all.idx: invalid bytes {declared_bytes!r}")
    elif int(declared_bytes) != len(raw):
        errors.append(f"t9-all.idx: bytes={declared_bytes} but t9a is {len(raw)} B")
    if meta.get("file") != t9a.name:
        errors.append(f"t9-all.idx: file={meta.get('file')!r}, expected {t9a.name!r}")

    source = meta.get("source")
    if source is not None:
        if "/" in source or "\\" in source:
            errors.append(f"t9-all.idx: source={source!r} must be a basename, not a path")
    source_sha = meta.get("sourceSha256")
    if source_sha is not None and not SHA_RE.match(source_sha):
        errors.append(f"t9-all.idx: invalid sourceSha256 {source_sha!r}")

    if len(buckets) != EXPECTED_BUCKETS:
        errors.append(f"t9-all.idx: {len(buckets)} buckets, expected {EXPECTED_BUCKETS}")

    if source_txt is not None:
        if not source_txt.is_file():
            errors.append(f"source text missing: {source_txt}")
        else:
            actual_source = sha256_file(source_txt)
            if source_sha is None:
                errors.append("t9-all.idx: no sourceSha256 to compare against --source-txt")
            elif actual_source != source_sha:
                errors.append(
                    f"source text sha256 {actual_source[:12]}… != idx sourceSha256 {source_sha[:12]}…"
                )
            info["source"] = {"name": source_txt.name, "sha256": actual_source}

    expected_offset = 0
    previous_prefix = ""
    previous_key = ""
    total_keys = 0
    total_words = 0
    duplicates = 0
    sample_indices = set()
    if samples > 0 and buckets:
        step = max(1, len(buckets) // samples)
        for index in range(0, min(len(buckets), samples * step), step):
            sample_indices.add(index)
        sample_indices.add(len(buckets) - 1)

    for index, entry in enumerate(buckets):
        prefix = entry["prefix"]
        if not PREFIX_RE.match(prefix):
            errors.append(f"t9-all.idx: bucket prefix {prefix!r} is not two digits 2-9")
        if prefix <= previous_prefix:
            errors.append(f"t9-all.idx: bucket {prefix} out of order after {previous_prefix}")
        previous_prefix = prefix
        if entry["offset"] != expected_offset:
            errors.append(f"t9-all.idx: bucket {prefix} offset {entry['offset']} != {expected_offset}")
        if entry["length"] <= 0:
            errors.append(f"t9-all.idx: bucket {prefix} has non-positive length")
            continue
        expected_offset = entry["offset"] + entry["length"]
        blob = raw[entry["offset"] : entry["offset"] + entry["length"]]
        try:
            shard = read_shard(blob)
        except (ValueError, zlib.error) as error:
            errors.append(f"t9a bucket {prefix}: {error}")
            continue
        if shard["key_count"] != entry["lines"]:
            errors.append(
                f"t9a bucket {prefix}: header keys {shard['key_count']} != idx lines {entry['lines']}"
            )
        try:
            records, _ = decode_keys(shard["keys"], shard["key_count"])
        except (IndexError, ValueError) as error:
            errors.append(f"t9a bucket {prefix}: key table decode failed: {error}")
            continue
        if len(records) != shard["key_count"]:
            errors.append(f"t9a bucket {prefix}: decoded {len(records)} keys, header {shard['key_count']}")
        if sum(count for _, count in records) != shard["word_count"]:
            errors.append(
                f"t9a bucket {prefix}: per-key words {sum(count for _, count in records)} != header {shard['word_count']}"
            )
        local_previous = previous_key
        for key, count in records:
            if not key.startswith(prefix):
                errors.append(f"t9a bucket {prefix}: key {key!r} lacks bucket prefix")
                break
            if key <= local_previous:
                errors.append(f"t9a bucket {prefix}: key {key!r} not ascending after {local_previous!r}")
                break
            if not 1 <= count <= CAPACITY_PER_KEY:
                errors.append(f"t9a bucket {prefix}: key {key!r} has {count} words (> {CAPACITY_PER_KEY})")
                break
            local_previous = key
        else:
            previous_key = local_previous
        try:
            pool = pool_summary(shard["pool"], shard["version"], shard["word_count"])
        except (IndexError, ValueError) as error:
            errors.append(f"t9a bucket {prefix}: pool {error}")
            pool = None
        total_keys += shard["key_count"]
        total_words += shard["word_count"]
        if index in sample_indices:
            try:
                decoded_entries, words = full_decode(blob)
            except (IndexError, ValueError, zlib.error) as error:
                errors.append(f"t9a bucket {prefix}: full decode failed: {error}")
                continue
            if len(decoded_entries) != shard["key_count"] or len(words) != shard["word_count"]:
                errors.append(f"t9a bucket {prefix}: full decode counts disagree with header")
            elif any(not 1 <= len(word) <= WORD_MAX_LEN for word in words):
                errors.append(f"t9a bucket {prefix}: decoded word length out of range")

    if expected_offset != len(raw):
        errors.append(f"t9-all.idx: buckets cover {expected_offset} B, container has {len(raw)} B")
    if total_keys != expect_keys:
        errors.append(
            f"t9a: {total_keys} keys total, expected {expect_keys} "
            f"(update EXPECTED_KEYS in tools/verify_t9_schema.py or pass --expect-keys)"
        )
    if total_words != EXPECTED_WORDS:
        errors.append(
            f"t9a: {total_words} words total, expected {EXPECTED_WORDS} "
            f"(update EXPECTED_WORDS in tools/verify_t9_schema.py when regenerating)"
        )
    info.update({"keys": total_keys, "words": total_words, "decoded_samples": len(sample_indices)})
    return errors, info


def check_schema(assets: Path, curated: Path | None, required: bool):
    errors: list[str] = []
    info: dict = {}
    path = assets / PINYIN_REL / "descriptor.json"
    if not path.is_file():
        if required:
            return [f"missing {path}"], info
        return [], {"schema": "absent"}
    try:
        schema = json.loads(path.read_text(encoding="utf-8")).get("schema", {})
    except (OSError, ValueError) as error:
        return [f"{path}: cannot parse: {error}"], info
    expected = {"formatVersion": 1, "capacityPerKey": CAPACITY_PER_KEY, "wordMaxLen": WORD_MAX_LEN}
    for key, value in expected.items():
        if schema.get(key) != value:
            errors.append(f"{path.name}: schema.{key}={schema.get(key)!r}, expected {value!r}")
    if curated is not None:
        if not curated.is_file():
            errors.append(f"curated TSV missing: {curated}")
        else:
            words = set()
            for raw in curated.read_text(encoding="utf-8").splitlines():
                line = raw.strip()
                if not line or line.startswith("#"):
                    continue
                words.add(line.split("\t")[0])
            if schema.get("curatedCount") != len(words):
                errors.append(
                    f"{path.name}: curatedCount={schema.get('curatedCount')!r}, "
                    f"curated TSV has {len(words)} unique words"
                )
            info["curated"] = len(words)
    return errors, info


def check_descriptor(assets: Path):
    errors: list[str] = []
    info: dict = {}
    path = assets / "descriptor.json"
    if not path.is_file():
        return [], {"descriptor": "absent"}
    try:
        desc = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError) as error:
        return [f"descriptor.json: cannot parse: {error}"], info
    files = desc.get("files") or {}
    want: dict[str, str] = {}
    for rel, digest in files.items():
        target = assets / rel
        if target.is_dir():
            want[rel] = ""
            continue
        if not target.is_file():
            errors.append(f"descriptor: missing file {rel}")
            continue
        want[rel] = sha256_file(target)
        if want[rel] != digest:
            errors.append(f"descriptor: sha mismatch {rel}")
    merged = dict(want)
    merged.update(desc.get("symlinks") or {})
    root = hashlib.sha256(", ".join(k + v for k, v in sorted(merged.items())).encode()).hexdigest()
    if root != desc.get("sha256"):
        errors.append("descriptor: root sha256 mismatch")
    pinyin = PINYIN_REL.as_posix()
    t9a_rel = f"{pinyin}/t9-all.t9a"
    idx_rel = f"{pinyin}/t9-all.idx"
    t9a_sha = want.get(t9a_rel)
    if t9a_sha and desc.get("t9aSha") not in (None, t9a_sha):
        errors.append("descriptor: t9aSha does not match actual t9-all.t9a")
    info["descriptor"] = {"root": desc.get("sha256"), "t9a": t9a_sha, "idx": want.get(idx_rel)}
    return errors, info


def main() -> int:
    parser = argparse.ArgumentParser(description="Verify the ninekey t9-all assets schema")
    parser.add_argument("--root", type=Path, default=DEFAULT_ASSETS,
                        help="assets root containing usr/share/fcitx5/pinyin (default: app/src/main/assets)")
    parser.add_argument("--t9a", type=Path, help="t9-all.t9a path (default: <root>/usr/share/fcitx5/pinyin/t9-all.t9a)")
    parser.add_argument("--idx", type=Path, help="t9-all.idx path (default: <root>/usr/share/fcitx5/pinyin/t9-all.idx)")
    parser.add_argument("--curated", type=Path, default=ROOT / "tools" / "t9_curated.tsv",
                        help="curated word TSV (default: tools/t9_curated.tsv)")
    parser.add_argument("--source-txt", type=Path, help="optional t9-all.txt to compare against sourceSha256")
    parser.add_argument("--expect-keys", type=int, default=EXPECTED_KEYS)
    parser.add_argument("--word-samples", type=int, default=4,
                        help="buckets to decode to text (default 4; 0 disables)")
    parser.add_argument("--skip-descriptor", action="store_true")
    parser.add_argument("--skip-schema", action="store_true")
    parser.add_argument("--json", action="store_true")
    parser.add_argument("--quiet", action="store_true")
    args = parser.parse_args()

    pinyin = args.root / PINYIN_REL
    t9a = args.t9a or pinyin / "t9-all.t9a"
    idx = args.idx or pinyin / "t9-all.idx"
    curated = args.curated if args.curated and Path(args.curated).is_file() else None

    errors, info = check_container(t9a, idx, args.source_txt, args.word_samples, args.expect_keys)
    required = args.root.resolve() == DEFAULT_ASSETS.resolve() and not args.skip_schema
    schema_errors, schema_info = check_schema(args.root, curated, required)
    errors.extend(schema_errors)
    descriptor_errors, descriptor_info = ([], {})
    if not args.skip_descriptor:
        descriptor_errors, descriptor_info = check_descriptor(args.root)
        errors.extend(descriptor_errors)
    info.update(schema_info)
    info.update(descriptor_info)

    ok = not errors
    if args.json:
        print(json.dumps({"ok": ok, "errors": errors, "info": info}, ensure_ascii=False, indent=2))
    else:
        if not args.quiet:
            for key in ("t9a", "source", "descriptor"):
                if key in info:
                    print(f"  {key}: {utf8(info[key])}")
            print(f"  schema: {utf8(schema_info)}")
        if errors:
            for item in errors:
                print(f"  - {item}", file=sys.stderr)
        print(
            ("PASS" if ok else "FAIL") +
            f" t9-schema: {info.get('buckets', '?')} buckets, "
            f"{info.get('keys', 0):,} keys, {info.get('words', 0):,} words, "
            f"curated {info.get('curated', '-')}, "
            f"decoded {info.get('decoded_samples', 0)} buckets to text"
        )
    return 0 if ok else 1


def utf8(value) -> str:
    return json.dumps(value, ensure_ascii=False)


if __name__ == "__main__":
    sys.exit(main())
