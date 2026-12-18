#!/usr/bin/env python3
"""Audit and deterministically deduplicate *distribution* dictionaries.

This is a build-time tool. It NEVER reads or rewrites the phone's learned
history, user.dict, customphrase, backups or imported personal dictionaries.

Examples:
    python tools/lexicon/deduplicate_downloadables.py \
      --baseline libime:/tmp/sc.txt \
      --pack rime-ice:rime:/tmp/base.dict.yaml \
      --pack thuocl:thuocl:/tmp/THUOCL_medical.txt \
      --pack sogou:libime:/tmp/user-provided-scel-converted.txt \
      --out /tmp/verified-lexicon-text

Inputs are local, explicitly selected text sources. This tool does not scrape
Sogou or claim permission to redistribute a user-imported SCEL file.
Binary .dict -> text and text -> .dict require the project's fixed
libime_pinyindict. The outputs use cost=0 placeholders and are audit/staging ONLY, NOT distributable
Android packs. Repeat --active-pack ID to rebuild an enabled subset from original
sources. Priority follows --pack declaration order, never --active-pack order.
Use a new/empty output directory for each combination.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import unicodedata
from collections import defaultdict
from pathlib import Path
from typing import Iterator

PINYIN = re.compile(r"[a-z]+(?:'[a-z]+)*\Z")
CHINESE = re.compile(r"[\u3400-\u9fff\U00020000-\U0002fa1f]")
SLUG = re.compile(r"[a-z][a-z0-9-]*\Z")


def spelling(value: str) -> str | None:
    value = unicodedata.normalize("NFKC", value.strip()).lower()
    value = value.replace("ü", "v").replace("u:", "v")
    value = "'".join(value.replace("'", " ").split())
    return value if PINYIN.fullmatch(value) else None


def word_key(value: str) -> str | None:
    value = unicodedata.normalize("NFC", value.strip())
    # Only trim peripheral whitespace. Do not collapse internal whitespace or
    # change characters: the source lexeme is meaningful.
    return value if value and CHINESE.search(value) and "\t" not in value else None


def thuocl_pinyin(word: str, overrides: dict[str, str]) -> str:
    if word in overrides:
        return overrides[word]
    try:
        from pypinyin import Style, lazy_pinyin
    except ImportError as ex:
        raise RuntimeError("THUOCL requires pinned pypinyin and reviewed overrides") from ex
    # Automated reading is a candidate, not evidence that proper names are correct.
    return "'".join(lazy_pinyin(word, style=Style.NORMAL, errors="default"))


def iter_source(kind: str, path: Path, overrides: dict[str, str]) -> Iterator[tuple[str, str]]:
    if kind not in ("rime", "thuocl", "libime", "tsv"):
        raise ValueError("unsupported source kind: " + kind)
    in_entries = kind != "rime"
    with path.open(encoding="utf-8-sig", newline="") as input_file:
        for line_number, line in enumerate(input_file, 1):
            line = line.rstrip("\r\n")
            if kind == "rime":
                if not in_entries:
                    if line.strip() == "...":
                        in_entries = True
                    continue
                if not line or line.lstrip().startswith("#"):
                    continue
                parts = line.split("\t")
                if len(parts) < 2:
                    continue
                yield parts[0], parts[1]
            elif kind == "thuocl":
                if not line.strip():
                    continue
                columns = line.split("\t")
                if len(columns) < 2 or not columns[1].strip().isdigit():
                    # Reject instead of treating malformed DF as a candidate score.
                    continue
                yield columns[0], thuocl_pinyin(columns[0], overrides)
            elif kind == "tsv":
                parts = line.split("\t")
                if len(parts) < 2 or parts[0] in ("词语", "word"):
                    continue
                yield parts[0], parts[1]
            else:
                if not line or line.lstrip().startswith("#"):
                    continue
                # libime_pinyindict -d usually emits "词语 pin'yin cost".
                fields = line.split()
                if len(fields) < 2:
                    continue
                yield fields[0], fields[1]


def source_spec(value: str, baseline: bool) -> tuple[str, str, Path]:
    tokens = value.split(":", 1 if baseline else 2)
    if baseline:
        if len(tokens) != 2:
            raise argparse.ArgumentTypeError("baseline needs kind:path")
        kind, file_name = tokens
        return "builtin", kind, Path(file_name)
    if len(tokens) != 3:
        raise argparse.ArgumentTypeError("pack needs name:kind:path")
    name, kind, file_name = tokens
    if not SLUG.fullmatch(name):
        raise argparse.ArgumentTypeError("invalid pack id")
    return name, kind, Path(file_name)


def deduplicate(
    baseline: list[tuple[str, str, Path]],
    packs: list[tuple[str, str, Path]],
    out: Path,
    overrides: dict[str, str] | None = None,
    active_packs: list[str] | None = None,
) -> dict:
    # Every run starts from original sources, never previously pruned artifacts.
    # Validate all declarations, including inactive packs, before creating outputs.
    if not packs:
        raise ValueError("at least one pack is required")
    pack_names = [name for name, _, _ in packs]
    if len(set(pack_names)) != len(pack_names):
        raise ValueError("pack ids must be unique")
    if any(not SLUG.fullmatch(name) or name == "builtin" for name in pack_names):
        raise ValueError("invalid or reserved pack id")
    for _, kind, path in baseline + packs:
        if kind not in ("rime", "thuocl", "libime", "tsv"):
            raise ValueError("unsupported source kind: " + kind)
        if not path.is_file():
            raise FileNotFoundError(path)
    if active_packs is not None:
        if not active_packs or len(set(active_packs)) != len(active_packs):
            raise ValueError("active pack selection must be nonempty and unique")
        unknown = set(active_packs) - set(pack_names)
        if unknown:
            raise ValueError("unknown active pack ids: " + ", ".join(sorted(unknown)))
    active_names = set(pack_names if active_packs is None else active_packs)
    active_sources = [pack for pack in packs if pack[0] in active_names]
    if out.exists() and (not out.is_dir() or any(out.iterdir())):
        raise ValueError("output directory must be empty; use a fresh staging directory for each combination")
    overrides = overrides or {}
    seen: dict[tuple[str, str], str] = {}
    reports: dict[str, dict] = {}
    selected: dict[str, list[tuple[str, str]]] = defaultdict(list)

    for name, kind, path in baseline + active_sources:
        if not path.is_file():
            raise FileNotFoundError(path)
        is_baseline = (name == "builtin")
        if not is_baseline and name in reports:
            raise ValueError("duplicate pack id: " + name)
        info = {"input": 0, "invalid": 0, "already_in_base_or_earlier_pack": 0,
                "unique": 0, "file": str(path),
                "source_sha256": hashlib.sha256(path.read_bytes()).hexdigest()}
        for word, raw_pinyin in iter_source(kind, path, overrides):
            info["input"] += 1
            key_word = word_key(word)
            key_pinyin = spelling(raw_pinyin)
            if key_word is None or key_pinyin is None:
                info["invalid"] += 1
                continue
            key = (key_word, key_pinyin)
            if key in seen:
                info["already_in_base_or_earlier_pack"] += 1
                continue
            seen[key] = name
            info["unique"] += 1
            if not is_baseline:
                selected[name].append(key)
        if not is_baseline:
            reports[name] = info

    out.mkdir(parents=True, exist_ok=True)
    artifacts: dict[str, dict] = {}
    for name, _, _ in active_sources:
        words = sorted(selected[name])
        data = "".join("{} {} 0\n".format(word, pinyin) for word, pinyin in words)
        result = out / (name + ".txt")
        result.write_text(data, encoding="utf-8", newline="\n")
        artifacts[name] = {
            "source": str(result), "entries": len(words),
            "sha256": hashlib.sha256(data.encode("utf-8")).hexdigest(),
        }
    report = {
        "schema": 2,
        "key": "Unicode NFC surface + normalized apostrophe-separated pinyin",
        "score_policy": "cost=0 staging placeholder; source weights are not preserved; no native LM/history rewrite",
        "output_usage": "audit/staging only; not directly distributable",
        "distributable": False,
        "native_ranking_validated": False,
        "selection_mode": "all_declared" if active_packs is None else "explicit_subset",
        "available_packs": pack_names,
        "requested_active_packs": active_packs,
        "active_packs": [name for name, _, _ in active_sources],
        "inactive_packs": [name for name in pack_names if name not in active_names],
        "priority": [name for name, _, _ in active_sources],
        "baseline_excluded": True,
        "cross_pack_disjoint": True,
        "warning": "Audit/staging only: cost=0 outputs discard source weights and are NOT directly "
                   "distributable. Native candidate ranking has not been validated. Regenerate from "
                   "original sources whenever the enabled pack combination changes.",
        "limitations": [
            "Deduplication preserves surface+pinyin coverage only for the reported active combination "
            "relative to the supplied baseline; it does not preserve score/ranking equivalence.",
            "Changing runtime enable/disable switches alone is insufficient; rebuild the selected "
            "combination from original sources before using these disjoint artifacts.",
            "THUOCL readings may be automatically guessed by pypinyin unless overridden; proper names "
            "and polyphonic readings require review. Supplied overrides are not independently verified.",
            "Fixed native libime compilation, licensing/provenance checks, ranking regressions and "
            "production integration remain required before distribution.",
        ],
        "packs": reports,
        "artifacts": artifacts,
    }
    (out / "dedup-report.json").write_text(
        json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )
    return report


def main() -> None:
    parser = argparse.ArgumentParser(description="Audit/staging deduplication only; cost=0 outputs are not distributable")
    parser.add_argument("--baseline", action="append", default=[])
    parser.add_argument("--pack", action="append", required=True)
    parser.add_argument("--active-pack", action="append", default=None,
                        help="Repeat to rebuild only these declared pack ids from original sources; --pack order sets priority")
    parser.add_argument("--out", required=True, type=Path, help="New or empty staging directory; never reuse a previous combination")
    parser.add_argument("--pinyin-overrides", type=Path)
    args = parser.parse_args()
    overrides = {}
    if args.pinyin_overrides:
        overrides = json.loads(args.pinyin_overrides.read_text(encoding="utf-8"))
        if not isinstance(overrides, dict):
            raise ValueError("pinyin overrides must be a JSON object")
    baseline = [source_spec(item, True) for item in args.baseline]
    packs = [source_spec(item, False) for item in args.pack]
    if len({name for name, _, _ in packs}) != len(packs):
        parser.error("pack ids must be unique")
    print(json.dumps(deduplicate(baseline, packs, args.out, overrides, args.active_pack),
                     ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
