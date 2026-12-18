#!/usr/bin/env python3
"""Report whether LogBatcher is wired into production code (PAT-3 / PWR-5).

The batching class and its unit tests exist, but production call sites do not:
`LogBatcher` is currently referenced only by its own file and test. This checker
makes that gap visible without changing app code (task-38 is docs/tools only).

    python tools/release/check_pat3_wiring.py            # report; exit 1 if unwired
    python tools/release/check_pat3_wiring.py --json
    python tools/release/check_pat3_wiring.py --allow-unwired  # report-only (exit 0)

After the wiring PR lands, this returns 0 and the release checklist can require it.
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

SRC = "app/src/main/java"
CLASS = "LogBatcher"


def repo_root() -> Path:
    return Path(__file__).resolve().parents[2]


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--json", action="store_true")
    ap.add_argument("--allow-unwired", action="store_true", help="未接线也返回 0（仅报告）")
    args = ap.parse_args()

    root = repo_root()
    src = root / SRC
    hits: list[dict] = []
    files = 0
    for path in sorted(src.rglob("*")):
        if path.suffix not in {".kt", ".java"} or not path.is_file():
            continue
        files += 1
        text = path.read_text(encoding="utf-8", errors="replace")
        for lineno, line in enumerate(text.splitlines(), 1):
            if re.search(rf"\b{CLASS}\b", line):
                hits.append({"file": str(path.relative_to(root)).replace("\\", "/"),
                             "line": lineno, "text": line.strip()})
    production = [h for h in hits
                  if "/utils/LogBatcher." not in h["file"]
                  and not h["file"].endswith("LogBatcherTest.kt")]
    result = {
        "class": CLASS,
        "scannedFiles": files,
        "references": hits,
        "productionReferences": production,
        "wired": bool(production),
    }
    if args.json:
        print(json.dumps(result, ensure_ascii=False, indent=2))
    else:
        print(f"扫描 {files} 个 Java/Kotlin 文件；{CLASS} 引用 {len(hits)} 处")
        for h in hits:
            print(f"  {h['file']}:{h['line']}  {h['text']}")
        print()
        if production:
            print(f"结果: 已接线（{len(production)} 处生产引用）")
        else:
            print("结果: 未接线——只有类本身和单测引用，符合当前已知 partial 状态。")
            print("接线建议见 docs/PAT3_LOG_BATCHING.md；本检查器在接线后应返回 0。")
    if result["wired"]:
        return 0
    return 0 if args.allow_unwired else 1


if __name__ == "__main__":
    raise SystemExit(main())
