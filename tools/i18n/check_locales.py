#!/usr/bin/env python3
"""N2: 三语字符串资源集合校验（key 集合 / 格式参数 / 命名规范）。

规则（与 docs/development-v058/iteration18/hardening-20261114/I18N.md 一致）：
  * values/ 为默认（英文）基准，values-zh-rCN、values-zh-rTW 等翻译目录必须与其
    key 集合完全一致：缺失 = 错误，多出 = 错误；
  * 同一语言内 key 重复 = 错误（aapt 也会失败）；
  * 同一 key 在默认语言与译文之间的格式参数（%1$s / %d / %.1f 等）必须一致 = 错误，
    否则运行时 `getString` 会抛 IllegalFormatException；
  * 命名规范：小写 snake_case、无首尾下划线、无双下划线；i18n_ 前缀的第二段
    （模块名）必须在模块白名单内，否则告警（可用 --strict-naming 升级为错误）；
  * 分组规范（UNI-3）：每个 strings 文件只放自己那一族 key（如 strings_i18n_dict.xml
    只放 i18n_dict_*），且同一族的 key 必须连续出现、不能被别的族切开；规则表见
    tools/i18n/NAMING.md。默认只告警，--strict 升级为错误；
  * 与默认语言逐字相同的译文只做提示（info），不算错误。

用法：
    python tools/i18n/check_locales.py                # 人类可读报告，错误时退出码 1
    python tools/i18n/check_locales.py --json         # 机器可读
    python tools/i18n/check_locales.py --strict       # 命名 + 分组问题都算错误
    python tools/i18n/check_locales.py --strict-naming
    python tools/i18n/check_locales.py --res-dir app/src/main/res
"""

from __future__ import annotations

import argparse
import json
import re
import sys
import xml.etree.ElementTree as ET
from collections import Counter
from pathlib import Path

DEFAULT_LOCALE_DIR = "values"
DEFAULT_RES_DIR = "app/src/main/res"

KEY_NAME_RE = re.compile(r"^[a-z][a-z0-9_]*$")
FORMAT_SPEC_RE = re.compile(r"%(?:\d+\$)?[-#+ 0,(]*\d*(?:\.\d+)?[a-zA-Z%]")

# i18n_<module>_<...> 的模块白名单（按仓库实际目录归纳，新增模块需同步本表与 I18N.md）
I18N_MODULE_ALLOWLIST = {
    "battery",
    "character",
    "comma",
    "correction",
    "entities",
    "rime",
    "dict",
    "fix",
    "fix2",
    "float",
    "guide",
    "im",
    "inline",
    "input",
    "license",
    "link",
    "m2",
    "misc",
    "models",
    "ninekey",
    "personal",
    "power",
    "runtime",
    "settings",
    "storage",
    "theme",
    "tr",
    "trh",
    "qs",
    "kb",
    "screenshot",
}

# 历史上游遗留、改名会牵动 Kotlin 的 key：只提示不报错
LEGACY_NAME_ALLOWLIST = {
    "_not_available_",
    "import_",
    "default_",
    "_cannot_be_empty",
}


def parse_strings(path: Path, nontranslatable: set[str] | None = None) -> dict[str, str]:
    """解析一个资源文件里所有 <string> / <item type="string">。"""
    tree = ET.parse(path)
    out: dict[str, str] = {}
    for el in tree.getroot():
        if nontranslatable is not None and el.get("translatable") == "false" and el.get("name"):
            nontranslatable.add(el.get("name"))
        if el.tag == "string" and el.get("name"):
            out[el.get("name")] = "".join(el.itertext())
        elif el.tag == "item" and el.get("name") and el.get("type") == "string":
            out[el.get("name")] = "".join(el.itertext())
    return out


def locale_dirs(res_dir: Path) -> list[Path]:
    return sorted(
        d
        for d in res_dir.iterdir()
        if d.is_dir() and d.name.startswith("values") and d.name != "values-night"
    )


def load_locale(res_dir: Path, dirname: str, nontranslatable: set[str] | None = None) -> tuple[dict[str, str], dict[str, str], list[str]]:
    """返回 (key -> value, key -> 文件名, 解析错误列表)。"""
    values: dict[str, str] = {}
    origin: dict[str, str] = {}
    errors: list[str] = []
    for f in sorted((res_dir / dirname).glob("*.xml")):
        try:
            parsed = parse_strings(f, nontranslatable)
        except ET.ParseError as exc:
            errors.append(f"{f}: XML 解析失败: {exc}")
            continue
        for key, value in parsed.items():
            if key in values:
                errors.append(
                    f"{f}: key 重复: {key}（首次出现于 {origin[key]}）"
                )
                continue
            values[key] = value
            origin[key] = f.name
    return values, origin, errors


def format_signature(value: str) -> list[str]:
    return sorted(FORMAT_SPEC_RE.findall(value))


def is_format_only(value: str) -> bool:
    """只含格式参数/数字/标点的值（如 '%1$d ms'、'、'）不需要翻译。"""
    rest = FORMAT_SPEC_RE.sub("", value)
    rest = re.sub(r"[\s\d.,;:!?'\"()\[\]{}\\-]+", "", rest)
    return not rest


def naming_problems(key: str) -> list[str]:
    problems: list[str] = []
    if not KEY_NAME_RE.match(key):
        problems.append("必须是小写 snake_case（[a-z][a-z0-9_]*）")
    if key.startswith("_") or key.endswith("_"):
        problems.append("首/尾不允许下划线")
    if "__" in key:
        problems.append("不允许连续下划线")
    if key.startswith("i18n_"):
        parts = key.split("_")
        module = parts[1] if len(parts) > 1 else ""
        if module not in I18N_MODULE_ALLOWLIST:
            problems.append(
                f"i18n_ 模块名 '{module}' 不在白名单 {sorted(I18N_MODULE_ALLOWLIST)}"
            )
    return problems


# 每文件只允许一族 key；未登记的文件只允许 legacy（上游遗留）键。
# 新增 strings 文件时同步本表与 tools/i18n/NAMING.md。
FILE_EXPECTED_FAMILIES: dict[str, set[str]] = {
    "strings_i18n_battery.xml": {"i18n_battery"},
    "strings_i18n_dict.xml": {"i18n_dict"},
    "strings_i18n_fix.xml": {"i18n_fix", "i18n_im", "i18n_theme"},
    "strings_i18n_fix2.xml": {"i18n_fix2"},
    "strings_i18n_float.xml": {"i18n_float"},
    "strings_i18n_comma.xml": {"i18n_comma"},
    "strings_i18n_correction.xml": {"i18n_correction"},
    "strings_i18n_entities.xml": {"i18n_entities"},
    "strings_i18n_guide.xml": {"i18n_guide"},
    "strings_i18n_inline.xml": {"i18n_inline"},
    "strings_i18n_input.xml": {"i18n_input", "i18n_ninekey", "i18n_kb"},
    "strings_i18n_link.xml": {"i18n_link"},
    "strings_i18n_misc.xml": {"i18n_misc", "i18n_rime"},
    "strings_i18n_misc2.xml": {"i18n_m2"},
    "strings_i18n_license.xml": {"i18n_license"},
    "strings_i18n_models.xml": {"i18n_models"},
    "strings_i18n_ninekey_pack.xml": {"i18n_ninekey"},
    "strings_i18n_personal_dict.xml": {"i18n_personal"},
    "strings_i18n_power.xml": {"i18n_power"},
    "strings_i18n_settings.xml": {"i18n_settings", "i18n_rime"},
    "strings_i18n_theme.xml": {"i18n_theme"},
    "strings_i18n_translate.xml": {"i18n_tr"},
    "strings_i18n_qs.xml": {"i18n_qs"},
    "settings_search.xml": {"settings_search", "settings"},
    "strings_language_modes.xml": {"settings"},
    "settings_strings.xml": {"settings", "mascot", "legacy"},
}
DEFAULT_EXPECTED_FAMILIES = {"legacy"}
# 上游遗留的混合文件：不参与分组检查（新增键仍受命名规则约束）
FILE_GROUPING_EXEMPT = {"strings.xml"}

# 行级扫描：拿 key 与行号，用于判断同族 key 是否连续
STRING_ENTRY_RE = re.compile(r"^\s*<(string|item)\b([^>]*)>")
NAME_ATTR_RE = re.compile(r'\bname="([^"]+)"')
TYPE_ATTR_RE = re.compile(r'\btype="([^"]+)"')

# 非 i18n_ 前缀的分组（与资源文件组织一致；i18n_<module>_ 由模块名决定）
NON_I18N_FAMILY_PREFIXES = (
    "clipboard_sync",
    "clipboard",
    "settings_search",
    "settings",
    "storage",
    "search_page",
    "search_manual",
    "mascot",
    "grid",
    "table",
    "exception",
    "plugins",
)


def family_of(key: str) -> str:
    """key 所属的族：i18n_<module>_* → 'i18n_<module>'，其余按已知前缀，兜底 legacy。"""
    if key.startswith("i18n_"):
        parts = key.split("_")
        return "i18n_" + (parts[1] if len(parts) > 1 else "")
    for prefix in NON_I18N_FAMILY_PREFIXES:
        if key == prefix or key.startswith(prefix + "_"):
            return prefix
    return "legacy"


def scan_key_lines(path: Path) -> list[tuple[int, str]]:
    """返回 [(行号, key)]，保持文件顺序。"""
    out: list[tuple[int, str]] = []
    for line_no, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        m = STRING_ENTRY_RE.match(line)
        if not m:
            continue
        tag, attrs = m.group(1), m.group(2)
        name = NAME_ATTR_RE.search(attrs)
        if not name:
            continue
        if tag == "item":
            kind = TYPE_ATTR_RE.search(attrs)
            if not kind or kind.group(1) != "string":
                continue
        out.append((line_no, name.group(1)))
    return out


def grouping_problems(path: Path) -> list[dict]:
    """一个文件的族归属与连续性检查。"""
    expected = FILE_EXPECTED_FAMILIES.get(path.name, DEFAULT_EXPECTED_FAMILIES)
    issues: list[dict] = []
    current = None
    closed: set[str] = set()
    for line_no, key in scan_key_lines(path):
        family = family_of(key)
        if family not in expected:
            issues.append(
                {
                    "file": path.name,
                    "key": key,
                    "line": line_no,
                    "issue": "unexpected-family",
                    "detail": f"{family} 不属于该文件（允许 {sorted(expected)}）",
                }
            )
        if family != current:
            if family in closed:
                issues.append(
                    {
                        "file": path.name,
                        "key": key,
                        "line": line_no,
                        "issue": "split-family",
                        "detail": f"{family} 被切成多块（同族 key 必须连续）",
                    }
                )
            if current is not None:
                closed.add(current)
            current = family
    return issues


def check(res_dir: Path, strict_naming: bool, strict: bool = False) -> dict:
    base_dir = res_dir / DEFAULT_LOCALE_DIR
    if not base_dir.is_dir():
        raise SystemExit(f"找不到默认语言目录: {base_dir}")

    nontranslatable: set[str] = set()
    base, base_origin, errors = load_locale(res_dir, DEFAULT_LOCALE_DIR, nontranslatable)
    report: dict = {
        "res_dir": str(res_dir),
        "base_locale": DEFAULT_LOCALE_DIR,
        "base_keys": len(base),
        "locales": {},
        "errors": list(errors),
        "warnings": [],
        "info": [],
        "ok": True,
    }

    for d in locale_dirs(res_dir):
        if d.name == DEFAULT_LOCALE_DIR:
            continue
        values, origin, parse_errors = load_locale(res_dir, d.name)
        if not values and not parse_errors:
            continue
        entry: dict = {
            "keys": len(values),
            "missing": [],
            "extra": [],
            "format_mismatch": [],
            "untranslated": [],
            "note": "",
        }
        report["errors"].extend(parse_errors)

        for key in sorted(set(base) - set(values) - nontranslatable):
            entry["missing"].append({"key": key, "file": base_origin.get(key, ""), "en": base[key]})
        for key in sorted(set(values) - set(base)):
            entry["extra"].append({"key": key, "file": origin.get(key, ""), "value": values[key]})
        for key in sorted(set(base) & set(values)):
            a, b = format_signature(base[key]), format_signature(values[key])
            if a != b:
                entry["format_mismatch"].append(
                    {"key": key, "en_args": a, "localized_args": b,
                     "en": base[key], "localized": values[key]}
                )
            elif (
                values[key].strip() == base[key].strip()
                and not is_format_only(values[key])
            ):
                entry["untranslated"].append({"key": key, "value": values[key]})

        report["locales"][d.name] = entry

    if not report["errors"] and not report["locales"]:
        report["info"].append("未发现翻译目录，仅校验了默认语言")

    # 命名规范
    naming: list[dict] = []
    for key in sorted(base):
        if key in LEGACY_NAME_ALLOWLIST:
            continue
        problems = naming_problems(key)
        if problems:
            naming.append({"key": key, "file": base_origin.get(key, ""), "problems": problems})

    for entry in report["locales"].values():
        if entry["missing"] or entry["extra"] or entry["format_mismatch"]:
            report["errors"].append(
                f"{[k for k, v in report['locales'].items() if v is entry][0]}: "
                f"缺失 {len(entry['missing'])}，多出 {len(entry['extra'])}，"
                f"格式参数不一致 {len(entry['format_mismatch'])}"
            )

    if naming:
        message = f"命名规范问题 {len(naming)} 个"
        if strict_naming:
            report["errors"].append(message + "（--strict-naming）")
        else:
            report["warnings"].append(message)
    report["naming"] = naming

    # 分组规范（只查默认语言目录，三语 key 集合已由上面的校验保证一致）
    grouping: list[dict] = []
    for path in sorted(base_dir.glob("*.xml")):
        if path.name in FILE_GROUPING_EXEMPT:
            continue
        grouping.extend(grouping_problems(path))
    report["grouping"] = grouping
    if grouping:
        message = f"分组规范问题 {len(grouping)} 个（见 tools/i18n/NAMING.md）"
        if strict:
            report["errors"].append(message + "（--strict）")
        else:
            report["warnings"].append(message)

    report["ok"] = not report["errors"]
    return report


def print_human(report: dict) -> None:
    print(f"资源目录: {report['res_dir']}")
    print(f"默认语言: {report['base_locale']}（{report['base_keys']} 个 key）")
    for locale, entry in report["locales"].items():
        print(f"\n[{locale}] {entry['keys']} 个 key")
        for item in entry["missing"]:
            print(f"  - 缺失 {item['key']}  ({item['file']})  en={item['en']!r}")
        for item in entry["extra"]:
            print(f"  + 多出 {item['key']}  ({item['file']})  = {item['value']!r}")
        for item in entry["format_mismatch"]:
            print(
                f"  ! 格式参数不一致 {item['key']}: en={item['en_args']} "
                f"localized={item['localized_args']}"
            )
        if entry["untranslated"]:
            print(f"  i 与英文完全相同（待翻译）{len(entry['untranslated'])} 个")
            for item in entry["untranslated"][:10]:
                print(f"      {item['key']} = {item['value']!r}")

    if report["naming"]:
        print("\n[命名规范]")
        for item in report["naming"]:
            print(f"  ~ {item['key']}  ({item['file']}): {'; '.join(item['problems'])}")

    if report.get("grouping"):
        print("\n[分组规范]")
        for item in report["grouping"]:
            print(f"  ~ {item['file']}:{item['line']} {item['key']}  {item['detail']}")

    for message in report["errors"]:
        print(f"\nERROR: {message}")
    for message in report["warnings"]:
        print(f"WARN:  {message}")
    print("\n结果:", "通过" if report["ok"] else "失败")


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description="三语字符串集合校验")
    parser.add_argument("--res-dir", default=DEFAULT_RES_DIR)
    parser.add_argument("--json", action="store_true", help="输出 JSON")
    parser.add_argument("--strict-naming", action="store_true", help="命名问题计为错误")
    parser.add_argument("--strict", action="store_true", help="命名 + 分组问题都计为错误")
    args = parser.parse_args(argv)

    report = check(Path(args.res_dir), args.strict_naming or args.strict, args.strict)
    if args.json:
        print(json.dumps(report, ensure_ascii=False, indent=2))
    else:
        print_human(report)
    return 0 if report["ok"] else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
