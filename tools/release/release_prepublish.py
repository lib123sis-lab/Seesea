#!/usr/bin/env python3
"""One release gate: version consistency + generated RELEASES index + doc links.

This is the "RELEASES 自动生成接入发布流程" entry point. It is intentionally a
wrapper instead of a fourth copy of the checks:

1. `check_versions.py` - version sources vs. the Latest table and GitHub Latest;
2. `gen_releases.py --write` (optional) / `--check` - the generated index block;
3. `check_doc_links.py --strict` - four-document cross links and single source.

It never creates, edits, uploads or deletes a GitHub Release. Run it before
`publish_public_apk.py` (public mirror) and before committing release docs.

Usage
-----
    python tools/release/release_prepublish.py
    python tools/release/release_prepublish.py --write     # refresh the index block first
    python tools/release/release_prepublish.py --skip-network
    python tools/release/release_prepublish.py --json
"""

from __future__ import annotations

import argparse
import json
import subprocess
import sys
from pathlib import Path

TOOLS = Path(__file__).resolve().parent


def repo_root() -> Path:
    return TOOLS.parents[1]


def run_step(name: str, cmd: list[str], cwd: Path, timeout: int = 300) -> dict:
    p = subprocess.run(cmd, cwd=str(cwd), text=True, encoding="utf-8",
                       stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                       timeout=timeout, check=False)
    return {
        "name": name,
        "cmd": cmd,
        "exit": p.returncode,
        "stdout": p.stdout,
        "stderr": p.stderr,
    }


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--write", action="store_true",
                    help="先运行 gen_releases.py --write 刷新 docs/RELEASES.md 的生成块")
    ap.add_argument("--skip-network", action="store_true",
                    help="check_versions.py 跳过 GitHub 查询（只做本地一致性）")
    ap.add_argument("--json", action="store_true", help="输出机器可读结果")
    args = ap.parse_args()

    root = repo_root()
    py = sys.executable
    results: list[dict] = []

    versions = [py, str(TOOLS / "check_versions.py")]
    if args.skip_network:
        versions.append("--skip-network")
    results.append(run_step("check_versions", versions, root))

    if args.write:
        results.append(run_step("gen_releases --write",
                                [py, str(TOOLS / "gen_releases.py"),
                                 "--write", "docs/RELEASES.md"], root))
    results.append(run_step("gen_releases --check",
                            [py, str(TOOLS / "gen_releases.py"),
                             "--check", "docs/RELEASES.md"], root))
    results.append(run_step("check_doc_links --strict",
                            [py, str(TOOLS / "check_doc_links.py"), "--strict"], root))

    ok = all(r["exit"] == 0 for r in results)
    if args.json:
        print(json.dumps({"ok": ok, "steps": results}, ensure_ascii=False, indent=2))
    else:
        for r in results:
            mark = "OK  " if r["exit"] == 0 else "FAIL"
            print(f"[{mark}] {' '.join(r['cmd'])}")
            for stream in (r["stdout"], r["stderr"]):
                text = (stream or "").strip()
                if text:
                    for line in text.splitlines()[-12:]:
                        print("       " + line)
        print()
        if ok:
            print("发布前检查通过。下一步（人工确认后）：")
            print("  python tools/release/publish_public_apk.py --apk <apk>          # dry-run")
            print("  python tools/release/publish_public_apk.py --apk <apk> --apply  # 上传公开镜像")
            print("  更新 RELEASES 当前 Latest 表后重新运行本脚本，再提交文档。")
        else:
            print("发布前检查失败：先修复上面第一个 FAIL，再重跑。")
    return 0 if ok else 1


if __name__ == "__main__":
    raise SystemExit(main())
