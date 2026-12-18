#!/usr/bin/env python3
"""PLAN3 48: 扫描 Kotlin/Java 源码里硬编码的中文字符串（键盘文案本地化审计）。

不跑 Gradle，只做静态扫描，用来把「还有多少用户可见文案没进 strings.xml」量化出来：

  * 默认只统计 **用户可见** 的行（Toast / setTitle / setMessage / setText / text = /
    contentDescription / hint / label / title 等 UI 调用里出现的中文字面量）；
  * `--all` 连同数据表一起统计（默认数据表只计数、不逐条列出）；
  * 注释、KDoc、license 头、字符串模板里的字段名都会被排除。

用法：
    python tools/i18n/check_hardcoded.py                  # 用户可见文案摘要 + Top 文件
    python tools/i18n/check_hardcoded.py --ui-only         # 逐条列出用户可见硬编码
    python tools/i18n/check_hardcoded.py --all --json      # 机器可读
    python tools/i18n/check_hardcoded.py --strict 500      # 用户可见条数超过 500 时退出码 1
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

DEFAULT_ROOTS = ["app/src/main/java"]
DEFAULT_EXCLUDE = [
    "input/calculator/CalculatorArtworkDrawable.kt",  # 美术资源名，不是界面文案
    "input/keyboard/layout",                          # 键位表数据
]

CJK_RE = re.compile(r"[\u4e00-\u9fff]")
STRING_LITERAL_RE = re.compile(r'"((?:[^"\\]|\\.)*)"')
COMMENT_LINE_RE = re.compile(r"^\s*(//|\*|/\*)")

UI_CALL_RE = re.compile(
    r"\b(Toast\.makeText|showToast|toast\(|setTitle|setMessage|setText|setHint|setError|"
    r"setNegativeButton|setPositiveButton|setNeutralButton|contentDescription|"
    r"summary|title\s*=|text\s*=|label\s*=|hint\s*=|placeholder\s*=)"
)


def scan_file(path: Path) -> dict:
    ui: list[dict] = []
    data: list[dict] = []
    try:
        lines = path.read_text(encoding="utf-8").split("\n")
    except UnicodeDecodeError:
        return {"ui": ui, "data": data}
    for number, line in enumerate(lines, start=1):
        if COMMENT_LINE_RE.match(line):
            continue
        for match in STRING_LITERAL_RE.finditer(line):
            value = match.group(1)
            if not CJK_RE.search(value):
                continue
            # 跳过 license / 项目名这类固定文案
            if "小企鹅输入法" in value or "SPDX" in value:
                continue
            item = {"line": number, "text": value}
            if UI_CALL_RE.search(line):
                ui.append(item)
            else:
                data.append(item)
    return {"ui": ui, "data": data}


def collect(roots: list[Path], excludes: list[str]) -> dict:
    result: dict = {"files": {}, "ui_total": 0, "data_total": 0}
    for root in roots:
        if not root.is_dir():
            continue
        for path in sorted(root.rglob("*")):
            if path.suffix not in (".kt", ".java"):
                continue
            rel = path.as_posix()
            if any(ex in rel for ex in excludes):
                continue
            hits = scan_file(path)
            if not hits["ui"] and not hits["data"]:
                continue
            result["files"][rel] = hits
            result["ui_total"] += len(hits["ui"])
            result["data_total"] += len(hits["data"])
    return result


def print_human(report: dict, ui_only: bool) -> None:
    ranked = sorted(report["files"].items(), key=lambda kv: -len(kv[1]["ui"]))
    print(f"用户可见中文硬编码: {report['ui_total']} 条，数据表类: {report['data_total']} 条")
    if ui_only:
        for path, hits in ranked:
            for hit in hits["ui"]:
                print(f"{path}:{hit['line']}: {hit['text']}")
        return
    print("\nTop 文件（用户可见条数）:")
    for path, hits in ranked[:15]:
        if not hits["ui"]:
            continue
        print(f"  {len(hits['ui']):4d}  {path}")


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description="硬编码中文文案扫描（键盘文案本地化审计）")
    parser.add_argument("--root", action="append", default=None, help="扫描根目录，可重复")
    parser.add_argument("--exclude", action="append", default=None, help="路径片段排除，可重复")
    parser.add_argument("--ui-only", action="store_true", help="逐条列出用户可见硬编码")
    parser.add_argument("--all", action="store_true", help="（保留）同时列出数据表条数，默认已统计")
    parser.add_argument("--json", action="store_true")
    parser.add_argument("--strict", type=int, default=None, metavar="N",
                        help="用户可见条数超过 N 时退出码 1")
    args = parser.parse_args(argv)

    roots = [Path(p) for p in (args.root or DEFAULT_ROOTS)]
    excludes = args.exclude or DEFAULT_EXCLUDE
    report = collect(roots, excludes)
    if args.json:
        print(json.dumps(report, ensure_ascii=False, indent=2))
    else:
        print_human(report, args.ui_only)
    if args.strict is not None and report["ui_total"] > args.strict:
        print(f"\n失败: 用户可见硬编码 {report['ui_total']} 条 > 阈值 {args.strict}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
