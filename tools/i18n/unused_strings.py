#!/usr/bin/env python3
"""N2/C1: 查找（并可删除）未被引用的字符串资源。

判定规则（保守）：
  * 强引用：源码/res/manifest 中出现 `R.string.<key>`、`@string/<key>`、
    `getIdentifier("<key>")`；
  * 弱引用：代码或资源里出现与 key 完全相同的标识符（防止反射/动态拼接等间接用法）；
  * 只有既无强引用、也无弱引用的 key 才判定为「未使用」，可被 --apply 删除。

默认 dry-run，只打印报告。删除时会在所有语言目录同步删除同名 key，并在删除后
重新解析 XML 自检（解析失败则不落盘）。

用法：
    python tools/i18n/unused_strings.py                      # 报告
    python tools/i18n/unused_strings.py --json               # 机器可读
    python tools/i18n/unused_strings.py --exclude-file 'strings_i18n_guide.xml'
    python tools/i18n/unused_strings.py --apply              # 真删（会先自检）
"""

from __future__ import annotations

import argparse
import json
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

DEFAULT_RES_DIR = "app/src/main/res"
DEFAULT_SRC_ROOTS = "app/src/main/java,app/src/test/java,app/src/main/res,app/src/main/AndroidManifest.xml,app/build.gradle.kts"

STRING_LINE_RE = re.compile(r'^\s*<string\s[^>]*\bname="([^"]+)"')
ITEM_STRING_LINE_RE = re.compile(r'^\s*<item\s[^>]*\bname="([^"]+)"[^>]*\btype="string"')
IDENT_RE = re.compile(r"[A-Za-z_][A-Za-z0-9_]*")
STRONG_REF_RES = [
    re.compile(r"R\.string\.([A-Za-z_][A-Za-z0-9_]*)"),
    re.compile(r"@string/([A-Za-z_][A-Za-z0-9_]*)"),
    re.compile(r"getIdentifier\(\s*\"([A-Za-z_][A-Za-z0-9_]*)\""),
]
ELEMENT_RE_TEMPLATE = (
    r"[ \t]*<string\b[^>]*\bname=\"{key}\"[^>]*>.*?</string>[ \t]*\r?\n?"
    r"|[ \t]*<string\b[^>]*\bname=\"{key}\"[^>]*/>[ \t]*\r?\n?"
    r"|[ \t]*<item\b[^>]*\bname=\"{key}\"[^>]*\btype=\"string\"[^>]*/>[ \t]*\r?\n?"
)


def defined_keys(res_dir: Path) -> tuple[dict[str, dict], list[str]]:
    """key -> {file, line, value}；以及解析错误。"""
    out: dict[str, dict] = {}
    errors: list[str] = []
    for f in sorted((res_dir / "values").glob("*.xml")):
        text = f.read_bytes().decode("utf-8")
        for lineno, line in enumerate(text.splitlines(), 1):
            m = STRING_LINE_RE.match(line) or ITEM_STRING_LINE_RE.match(line)
            if m:
                key = m.group(1)
                out.setdefault(key, {"file": f.name, "line": lineno, "path": str(f)})
        try:
            ET.fromstring(text)
        except ET.ParseError as exc:
            errors.append(f"{f}: {exc}")
    return out, errors


def iter_corpus(roots: list[Path]):
    for root in roots:
        if not root.exists():
            continue
        if root.is_file():
            yield root
            continue
        for f in root.rglob("*"):
            if f.is_file() and f.suffix in {".kt", ".java", ".xml", ".kts", ".pro", ".txt", ".json"}:
                yield f


def references(roots: list[Path], keys: dict[str, dict], res_dir: Path) -> tuple[set[str], set[str], list[str], int]:
    strong: set[str] = set()
    tokens: set[str] = set()
    errors: list[str] = []
    scanned = 0
    # 语言目录里定义的就是这些 key（同名 key 在所有语言重复定义），必须排除，否则永远"有引用"
    value_dirs = {p.resolve() for p in res_dir.glob("values*") if p.is_dir()}
    for f in iter_corpus(roots):
        try:
            resolved = f.resolve()
        except OSError:
            continue
        in_value_dir = any(parent == resolved.parent for parent in value_dirs)
        try:
            text = f.read_bytes().decode("utf-8", errors="replace")
        except OSError as exc:
            errors.append(f"{f}: {exc}")
            continue
        scanned += 1
        # 语言目录里的 @string/ 别名仍算引用，但不参与同名标识符统计（否则自匹配）
        for pattern in STRONG_REF_RES:
            strong.update(pattern.findall(text))
        if in_value_dir:
            continue
        tokens.update(IDENT_RE.findall(text))
    return strong, tokens, errors, scanned


def find_unused(
    res_dir: Path,
    src_roots: list[Path],
    exclude_files: list[str],
    exclude_keys: list[str],
    exclude_prefixes: list[str],
) -> dict:
    keys, parse_errors = defined_keys(res_dir)
    strong, tokens, ref_errors, scanned = references(src_roots, keys, res_dir)

    exclude_patterns = [re.compile(fnmatch_to_regex(p)) for p in exclude_files]
    unused, weak_only, excluded = [], [], []
    for key, meta in sorted(keys.items()):
        if key.startswith("tools:"):
            continue
        if key in exclude_keys:
            excluded.append({"key": key, **meta, "reason": "exclude-key"})
            continue
        if any(key.startswith(p) for p in exclude_prefixes):
            excluded.append({"key": key, **meta, "reason": "exclude-prefix"})
            continue
        if any(p.search(meta["file"]) for p in exclude_patterns):
            if key not in strong:
                excluded.append({"key": key, **meta, "reason": "exclude-file", "weak": key in tokens})
            continue
        if key in strong:
            continue
        if key in tokens:
            weak_only.append({"key": key, **meta})
        else:
            unused.append({"key": key, **meta})

    undefined = sorted(strong - set(keys))
    return {
        "res_dir": str(res_dir),
        "defined": len(keys),
        "scanned_files": scanned,
        "unused": unused,
        "weak_only": weak_only,
        "excluded": excluded,
        "undefined_refs": undefined,
        "errors": parse_errors + ref_errors,
    }


def fnmatch_to_regex(pattern: str) -> str:
    escaped = re.escape(pattern).replace(r"\*", ".*").replace(r"\?", ".")
    return "^" + escaped + "$"


def strip_elements(path: Path, keys: set[str]) -> tuple[int, str]:
    """删除文件中指定 key 的 <string>/<item> 元素，保持原行尾。"""
    raw = path.read_bytes()
    text = raw.decode("utf-8")
    removed = 0
    for key in keys:
        pattern = re.compile(ELEMENT_RE_TEMPLATE.format(key=re.escape(key)), re.S)
        text, n = pattern.subn("", text)
        removed += n
    return removed, text


def apply_removal(res_dir: Path, keys: list[str]) -> dict:
    wanted = set(keys)
    touched: dict[str, int] = {}
    targets = sorted((res_dir / "values").glob("*.xml")) + [
        f for d in sorted(res_dir.iterdir())
        if d.is_dir() and d.name.startswith("values-") and d.name != "values-night"
        for f in sorted(d.glob("*.xml"))
    ]
    for f in targets:
        text = f.read_bytes().decode("utf-8")
        present = {k for k in wanted if f'name="{k}"' in text}
        if not present:
            continue
        removed, new_text = strip_elements(f, present)
        try:
            ET.fromstring(new_text)
        except ET.ParseError as exc:
            raise SystemExit(f"删除后 XML 解析失败，已放弃: {f}: {exc}")
        f.write_bytes(new_text.encode("utf-8"))
        touched[str(f.relative_to(res_dir))] = removed
    return touched


def print_human(report: dict) -> None:
    print(f"资源目录: {report['res_dir']}")
    print(f"已定义字符串: {report['defined']}，扫描文件: {report['scanned_files']}")
    print(f"\n[未使用] {len(report['unused'])}")
    by_file: dict[str, list[dict]] = {}
    for item in report["unused"]:
        by_file.setdefault(item["file"], []).append(item)
    for fname, items in sorted(by_file.items()):
        print(f"  {fname} ({len(items)})")
        for item in items:
            print(f"    - {item['key']}  (L{item['line']})")
    if report["weak_only"]:
        print(f"\n[仅弱引用，保留] {len(report['weak_only'])}（代码里出现同名标识符，可能是动态用法）")
        for item in report["weak_only"][:40]:
            print(f"    ? {item['key']}  ({item['file']})")
    if report["excluded"]:
        print(f"\n[按规则跳过] {len(report['excluded'])}（由 --exclude-file/--exclude-key 指定）")
    if report["undefined_refs"]:
        print(f"\n[引用了但未定义] {len(report['undefined_refs'])}")
        for key in report["undefined_refs"]:
            print(f"    ! {key}")
    for err in report["errors"]:
        print(f"ERROR: {err}")


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description="未使用字符串资源报告")
    parser.add_argument("--res-dir", default=DEFAULT_RES_DIR)
    parser.add_argument("--src-roots", default=DEFAULT_SRC_ROOTS, help="逗号分隔的扫描根")
    parser.add_argument("--exclude-file", action="append", default=[],
                        help="按定义文件名跳过（可用通配符，可重复）")
    parser.add_argument("--exclude-key", action="append", default=[],
                        help="按 key 跳过（可重复）")
    parser.add_argument("--exclude-prefix", action="append", default=[],
                        help="按 key 前缀跳过（可重复，如 clipboard_sync）")
    parser.add_argument("--json", action="store_true")
    parser.add_argument("--apply", action="store_true", help="真正删除未使用的 key（所有语言同步）")
    args = parser.parse_args(argv)

    res_dir = Path(args.res_dir)
    roots = [Path(p) for p in args.src_roots.split(",") if p.strip()]
    report = find_unused(res_dir, roots, args.exclude_file, args.exclude_key, args.exclude_prefix)

    if args.json:
        print(json.dumps(report, ensure_ascii=False, indent=2))
    else:
        print_human(report)

    if args.apply:
        if report["errors"]:
            raise SystemExit("存在解析/扫描错误，拒绝删除")
        keys = [item["key"] for item in report["unused"]]
        if not keys:
            print("\n没有可删除的 key")
            return 0
        touched = apply_removal(res_dir, keys)
        print(f"\n已删除 {len(keys)} 个 key，涉及 {len(touched)} 个文件:")
        for path, count in sorted(touched.items()):
            print(f"  {path}: -{count}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
