#!/usr/bin/env python3
"""PR gate: user-facing changes need a changelog fragment; docs links must pass.

This is the local/CI-runnable half of "PR 强制检查 + 变更日志片段". The workflow
file itself is intentionally not edited here (the task scope is docs/tools); the
suggested CI wiring lives in docs/CHANGELOG_FRAGMENTS.md.

Rules
-----
* A change under `app/src/main/` (or `native/`) is user-facing and must either
  modify `CHANGELOG.md` or add/update a fragment in `docs/changelog.d/`.
* Fragment name: `YYYYMMDD-<slug>.md`; it must contain `category: <one of>` and
  a non-empty body. The release notes are assembled from those fragments.
* Documentation-only changes do not need a fragment but still run the link check.
* `--allow-no-fragment` is the explicit escape hatch for a docs-only hotfix.

Usage
-----
    python tools/release/pr_check.py
    python tools/release/pr_check.py --base origin/main
    python tools/release/pr_check.py --allow-no-fragment
    python tools/release/pr_check.py --json
"""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
from pathlib import Path

FRAGMENT_RE = re.compile(r"^(\d{8})-([a-z0-9][a-z0-9-]*[a-z0-9])\.md$")
CATEGORY_RE = re.compile(r"^category:\s*(\S+)\s*$", re.M)
CATEGORIES = {"feat", "fix", "perf", "docs", "build", "refactor", "test", "chore"}
USER_FACING_PREFIXES = ("app/src/main/", "native/")
FRAGMENT_DIR = "docs/changelog.d"


def repo_root() -> Path:
    return Path(__file__).resolve().parents[2]


def git(args: list[str], root: Path) -> str:
    p = subprocess.run(["git", *args], cwd=str(root), text=True, encoding="utf-8",
                       stdout=subprocess.PIPE, stderr=subprocess.PIPE, check=False)
    if p.returncode:
        raise RuntimeError(p.stderr.strip() or f"git {' '.join(args)} failed")
    return p.stdout


def pick_base(root: Path, requested: str | None) -> str:
    candidates = [requested] if requested else ["origin/main", "main", "HEAD~1"]
    for cand in candidates:
        if not cand:
            continue
        try:
            git(["rev-parse", "--verify", f"{cand}^{{commit}}"], root)
            return cand
        except RuntimeError:
            continue
    raise SystemExit("ERROR: 找不到比较基线（试过 origin/main、main、HEAD~1）；请用 --base 指定")


def changed_files(root: Path, base: str) -> list[str]:
    out = git(["diff", "--name-only", f"{base}...HEAD"], root)
    return [line.strip() for line in out.splitlines() if line.strip()]


def validate_fragment(path: Path) -> list[str]:
    problems: list[str] = []
    m = FRAGMENT_RE.match(path.name)
    if not m:
        problems.append(f"文件名应为 YYYYMMDD-<slug>.md: {path.name}")
    text = path.read_text(encoding="utf-8", errors="replace")
    cat = CATEGORY_RE.search(text)
    if not cat:
        problems.append(f"缺少 category: 行: {path.name}")
    elif cat.group(1) not in CATEGORIES:
        problems.append(f"未知 category {cat.group(1)!r}: {path.name}（允许 {', '.join(sorted(CATEGORIES))}）")
    body = CATEGORY_RE.sub("", text).strip()
    body = body.lstrip("# \n\t")
    if len(body) < 8:
        problems.append(f"正文太短（至少写一句用户可感知的变化）: {path.name}")
    if "TODO" in body.upper() or "待补" in body:
        problems.append(f"正文仍是占位符: {path.name}")
    return problems


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--base", help="git 比较基线，默认 origin/main -> main -> HEAD~1")
    ap.add_argument("--allow-no-fragment", action="store_true",
                    help="允许没有 fragment/CHANGELOG 改动（仅用于明确的 docs-only 例外）")
    ap.add_argument("--skip-links", action="store_true", help="跳过 check_doc_links.py")
    ap.add_argument("--json", action="store_true")
    args = ap.parse_args()

    root = repo_root()
    try:
        base = pick_base(root, args.base)
        files = changed_files(root, base)
    except (RuntimeError, SystemExit) as e:
        print(f"ERROR: {e}", file=sys.stderr)
        return 2

    user_facing = [f for f in files if f.startswith(USER_FACING_PREFIXES)]
    fragments = [f for f in files if f.startswith(FRAGMENT_DIR + "/") and f.endswith(".md")]
    changelog_changed = "CHANGELOG.md" in files
    problems: list[str] = []
    notes: list[str] = []

    if user_facing and not args.allow_no_fragment and not changelog_changed and not fragments:
        problems.append("改动包含用户可见代码，但没有 CHANGELOG.md 修改或 "
                        f"{FRAGMENT_DIR}/YYYYMMDD-*.md 片段；加片段，或用 --allow-no-fragment 说明例外")
    if not user_facing:
        notes.append("没有 app/src/main 或 native 改动，不要求变更片段")

    for rel in fragments:
        path = root / rel
        if not path.is_file():
            problems.append(f"片段被删除或不存在: {rel}")
            continue
        problems.extend(validate_fragment(path))

    if changelog_changed and not fragments:
        notes.append("直接修改了 CHANGELOG.md（历史做法）；新改动优先用 docs/changelog.d/ 片段")

    link_exit = 0
    link_out = ""
    if not args.skip_links:
        p = subprocess.run([sys.executable, str(root / "tools/release/check_doc_links.py"), "--strict"],
                           cwd=str(root), text=True, encoding="utf-8",
                           stdout=subprocess.PIPE, stderr=subprocess.PIPE, check=False)
        link_exit = p.returncode
        link_out = (p.stdout + p.stderr).strip()
        if link_exit:
            problems.append("check_doc_links.py --strict 失败")
            notes.append(link_out.splitlines()[-1] if link_out else "")

    ok = not problems
    if args.json:
        print(json.dumps({
            "ok": ok, "base": base, "changed": files, "user_facing": user_facing,
            "fragments": fragments, "problems": problems, "notes": notes,
            "link_exit": link_exit,
        }, ensure_ascii=False, indent=2))
    else:
        print(f"基线     : {base}")
        print(f"变更文件 : {len(files)}（用户可见 {len(user_facing)}，片段 {len(fragments)}）")
        for f in user_facing:
            print(f"  user-facing: {f}")
        for f in fragments:
            print(f"  fragment   : {f}")
        for n in notes:
            if n:
                print(f"  note       : {n}")
        print()
        if ok:
            print("PR 检查通过。")
        else:
            print("PR 检查失败：")
            for p in problems:
                print(f"  - {p}")
    return 0 if ok else 1


if __name__ == "__main__":
    raise SystemExit(main())
