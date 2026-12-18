#!/usr/bin/env python3
"""UX-5: 校验设置搜索别名表（SettingsSearchAliases.java）覆盖全部设置页且四组非空。

不跑 Gradle 也能验证：
  * SettingsActions.kt 里 SettingsDestination 的每一项都必须在别名表里有 case；
  * 每个 case 必须恰好返回一个 AliasGroup，且简中/繁中/英文/拼音首字母四个字符串字面量都非空；
  * 同一 destination 的简中/繁中组必须含汉字，英文组必须含 ASCII 字母；
  * 拼音首字母只能是小写字母/数字/空格（PLAN3 130）；
  * 别名表里不允许出现 SettingsDestination 中不存在的 case（拼写漂移）；
  * SettingsSearchCatalog.kt 里 section(...) 登记的二级页 key 必须在
    KeyboardSettingsFragment.kt 里有同名 Preference，且标题资源在三种语言里都有。

用法：
    python tools/i18n/check_search_aliases.py
    python tools/i18n/check_search_aliases.py --json
    python tools/i18n/check_search_aliases.py --catalog <path> --fragment <path>
    python tools/i18n/check_search_aliases.py --res-dir app/src/main/res/values \\
        --res-dir app/src/main/res/values-zh-rCN --res-dir app/src/main/res/values-zh-rTW

退出码：0 通过，1 有错误（CI 可直接调用，不需要 Gradle）。
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

DEFAULT_JAVA = "app/src/main/java/org/fcitx/fcitx5/android/ui/main/settings/search/SettingsSearchAliases.java"
DEFAULT_ACTIONS = "app/src/main/java/org/fcitx/fcitx5/android/ui/main/settings/search/SettingsActions.kt"
DEFAULT_CATALOG = "app/src/main/java/org/fcitx/fcitx5/android/ui/main/settings/search/SettingsSearchCatalog.kt"
DEFAULT_FRAGMENT = "app/src/main/java/org/fcitx/fcitx5/android/ui/main/settings/behavior/KeyboardSettingsFragment.kt"
DEFAULT_RES_DIRS = ("app/src/main/res/values", "app/src/main/res/values-zh-rCN", "app/src/main/res/values-zh-rTW")

ENUM_START_RE = re.compile(r"enum\s+class\s+SettingsDestination\b[^{]*\{")
CASE_RE = re.compile(r"case\s+([A-Z][A-Z0-9_]*)\s*:")
GROUP_RE = re.compile(r"new\s+AliasGroup\(\s*(.*?)\)\s*;", re.S)
STRING_LITERAL_RE = re.compile(r'"((?:[^"\\]|\\.)*)"')
CJK_RE = re.compile(r"[\u3400-\u9fff]")
ASCII_RE = re.compile(r"[A-Za-z]")
INITIALS_RE = re.compile(r"[a-z0-9 ]+")
SECTION_RE = re.compile(r'section\(\s*"([a-z0-9_]+)"\s*,\s*R\.string\.([a-z0-9_]+)')
STRING_NAME_RE = re.compile(r'<string\s+name="([^"]+)"')


def enum_constants(actions: Path) -> list[str]:
    text = actions.read_text(encoding="utf-8")
    m = ENUM_START_RE.search(text)
    if not m:
        raise SystemExit(f"找不到 SettingsDestination 枚举: {actions}")
    # 取枚举体到与之匹配的右花括号之前
    depth = 1
    i = m.end()
    while i < len(text) and depth:
        if text[i] == "{":
            depth += 1
        elif text[i] == "}":
            depth -= 1
        i += 1
    body = text[m.end(): i - 1]
    body = body.split(";", 1)[0]
    names = re.findall(r"\b([A-Z][A-Z0-9_]*)\b", body)
    # 去掉构造函数形参名之类（枚举项只可能是大写标识符，这里已按大写过滤）
    seen: list[str] = []
    for name in names:
        if name not in seen:
            seen.append(name)
    return seen


def parse_java(java: Path) -> dict[str, list[str]]:
    text = java.read_text(encoding="utf-8")
    # 按 case 切块：每块从 case X: 到下一个 case 之前
    cases = list(CASE_RE.finditer(text))
    out: dict[str, list[str]] = {}
    for idx, m in enumerate(cases):
        end = cases[idx + 1].start() if idx + 1 < len(cases) else len(text)
        chunk = text[m.end(): end]
        group = GROUP_RE.search(chunk)
        name = m.group(1)
        if not group:
            out.setdefault(name, [])
            continue
        args = group.group(1)
        out[name] = STRING_LITERAL_RE.findall(args)
    return out


def check_sections(catalog: Path, fragment: Path, res_dirs: list[str], report: dict) -> None:
    """二级页索引：目录里登记的 section key 必须真的存在于设置页，标题资源必须三语齐全。"""
    if not catalog.is_file():
        report["errors"].append(f"找不到设置搜索索引: {catalog}")
        return
    catalog_text = catalog.read_text(encoding="utf-8")
    sections = SECTION_RE.findall(catalog_text)
    report["sections"] = [key for key, _ in sections]
    if not sections:
        report["warnings"].append("索引里没有二级页条目（键盘页拆分后应至少有 section_keyboard_*）")
        return
    fragment_text = fragment.read_text(encoding="utf-8") if fragment.is_file() else ""
    if not fragment.is_file():
        report["errors"].append(f"找不到键盘设置页: {fragment}")
    seen: set[str] = set()
    for key, title_res in sections:
        if key in seen:
            report["errors"].append(f"二级页索引 key 重复: {key}")
        seen.add(key)
        if fragment_text and f'"{key}"' not in fragment_text:
            report["errors"].append(f"二级页 {key} 在键盘设置页里没有对应 Preference 的 key")
        for res_dir in res_dirs:
            path = Path(res_dir)
            found = False
            if path.is_dir():
                for xml in path.glob("*.xml"):
                    if f'name="{title_res}"' in xml.read_text(encoding="utf-8", errors="ignore"):
                        found = True
                        break
            if not found:
                report["errors"].append(f"二级页标题 {title_res} 在 {res_dir} 缺失")


def check(java: Path, actions: Path, catalog: Path, fragment: Path, res_dirs: list[str]) -> dict:
    report: dict = {
        "java": str(java),
        "actions": str(actions),
        "catalog": str(catalog),
        "fragment": str(fragment),
        "enum": [],
        "sections": [],
        "errors": [],
        "warnings": [],
    }
    if not java.is_file():
        raise SystemExit(f"找不到别名表: {java}")
    if not actions.is_file():
        raise SystemExit(f"找不到枚举定义: {actions}")

    enums = enum_constants(actions)
    report["enum"] = enums
    table = parse_java(java)

    missing = [name for name in enums if name not in table]
    unknown = [name for name in table if name not in enums]
    for name in missing:
        report["errors"].append(f"SettingsDestination.{name} 缺少别名 case")
    for name in unknown:
        report["errors"].append(f"别名表里的 case {name} 不在 SettingsDestination 枚举中")

    empty: list[str] = []
    for name, values in table.items():
        if len(values) != 4:
            report["errors"].append(f"{name} 的 AliasGroup 需要 4 个非空字符串（简中/繁中/英文/拼音首字母），实际 {len(values)} 个")
            continue
        simplified, traditional, english, initials = values
        if not simplified.strip() or not traditional.strip() or not english.strip() or not initials.strip():
            empty.append(name)
            report["errors"].append(f"{name} 的别名组为空")
            continue
        if not CJK_RE.search(simplified):
            report["warnings"].append(f"{name} 的简中别名没有汉字: {simplified!r}")
        if not CJK_RE.search(traditional):
            report["warnings"].append(f"{name} 的繁中别名没有汉字: {traditional!r}")
        if not ASCII_RE.search(english):
            report["warnings"].append(f"{name} 的英文别名没有 ASCII 字母: {english!r}")
        if simplified == traditional:
            report["warnings"].append(f"{name} 的简中与繁中别名完全相同（可能漏翻译）")
        if CJK_RE.search(initials):
            report["errors"].append(f"{name} 的拼音首字母不应含汉字: {initials!r}")
        elif not INITIALS_RE.fullmatch(initials):
            report["errors"].append(f"{name} 的拼音首字母只能是小写字母/数字/空格: {initials!r}")

    report["ok"] = not report["errors"]
    check_sections(catalog, fragment, res_dirs, report)
    report["ok"] = not report["errors"]
    return report


def print_human(report: dict) -> None:
    print(f"别名表: {report['java']}")
    print(f"设置页: {report['actions']}（{len(report['enum'])} 个 destination）")
    print(f"搜索索引: {report['catalog']}（{len(report.get('sections', []))} 个二级页条目）")
    for message in report["errors"]:
        print(f"ERROR: {message}")
    for message in report["warnings"]:
        print(f"WARN:  {message}")
    print("\n结果:", "通过" if report["ok"] else "失败")


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description="设置搜索别名表校验")
    parser.add_argument("--java", default=DEFAULT_JAVA)
    parser.add_argument("--actions", default=DEFAULT_ACTIONS)
    parser.add_argument("--catalog", default=DEFAULT_CATALOG)
    parser.add_argument("--fragment", default=DEFAULT_FRAGMENT)
    parser.add_argument("--res-dir", action="append", dest="res_dirs",
                        help="字符串资源目录，可重复；缺省为 values / values-zh-rCN / values-zh-rTW")
    parser.add_argument("--json", action="store_true")
    args = parser.parse_args(argv)

    res_dirs = args.res_dirs or list(DEFAULT_RES_DIRS)
    report = check(Path(args.java), Path(args.actions), Path(args.catalog),
                   Path(args.fragment), res_dirs)
    if args.json:
        print(json.dumps(report, ensure_ascii=False, indent=2))
    else:
        print_human(report)
    return 0 if report["ok"] else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
