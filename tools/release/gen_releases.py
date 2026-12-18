#!/usr/bin/env python3
"""Generate/check the Release index in docs/RELEASES.md. Read-only.

Uses `gh api` (GET) and git; never creates, edits or deletes a release/tag.

    python tools/release/gen_releases.py --diff docs/RELEASES.md
    python tools/release/gen_releases.py --check docs/RELEASES.md
    python tools/release/gen_releases.py --write docs/RELEASES.md
    python tools/release/gen_releases.py --json
"""

from __future__ import annotations

import argparse
import datetime as dt
import difflib
import json
import re
import subprocess
import sys
from pathlib import Path

BEGIN = "<!-- BEGIN GENERATED RELEASE INDEX（tools/release/gen_releases.py --write） -->"
END = "<!-- END GENERATED RELEASE INDEX -->"
REPO = "lib123sis-lab/fcitx5-android-private"
DOC = "docs/RELEASES.md"
APK_RE = re.compile(r"\.apk$", re.I)
SHA_RE = re.compile(r"^[0-9a-f]{64}$")
TAG_RE = re.compile(r"^v(\d+\.\d+\.\d+)-(\d+)$")
TZ = dt.timezone(dt.timedelta(hours=8))


def root() -> Path:
    return Path(__file__).resolve().parents[2]


def run(cmd, cwd, timeout=120):
    try:
        p = subprocess.run(cmd, cwd=str(cwd), text=True, encoding="utf-8",
                           stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                           timeout=timeout, check=False)
    except FileNotFoundError as e:
        raise SystemExit(f"ERROR: 找不到 {cmd[0]}: {e}")
    except subprocess.TimeoutExpired:
        raise SystemExit(f"ERROR: 超时: {' '.join(cmd)}")
    if p.returncode:
        raise SystemExit(f"ERROR: 命令失败 ({p.returncode}): {' '.join(cmd)}\n{p.stderr.strip()}")
    return p.stdout


def load(repo: str, root_dir: Path, from_json: str | None) -> list[dict]:
    if from_json:
        raw = json.loads(Path(from_json).read_text(encoding="utf-8"))
    else:
        raw = json.loads(run(["gh", "api", "--paginate", "--slurp",
                              f"repos/{repo}/releases?per_page=100"], root_dir))
    if isinstance(raw, list) and raw and isinstance(raw[0], list):
        raw = [x for page in raw for x in page]
    if not isinstance(raw, list):
        raise SystemExit("ERROR: releases JSON 不是列表")
    return [r for r in raw if isinstance(r, dict) and not r.get("draft")]


def tag_commits(root_dir: Path) -> dict[str, str]:
    out: dict[str, str] = {}
    try:
        for tag in run(["git", "tag", "--list"], root_dir).split():
            try:
                out[tag] = run(["git", "rev-list", "-n", "1", tag], root_dir).strip()
            except SystemExit:
                pass
        remote = run(["git", "ls-remote", "--tags", "origin"], root_dir)
        peeled: dict[str, str] = {}
        for line in remote.splitlines():
            parts = line.split("\t")
            if len(parts) != 2 or not parts[1].startswith("refs/tags/"):
                continue
            tag = parts[1][10:]
            if tag.endswith("^{}"):
                peeled[tag[:-3]] = parts[0]
            else:
                out.setdefault(tag, parts[0])
        out.update(peeled)
    except SystemExit:
        pass
    return out


def apks(release: dict) -> list[dict]:
    return [a for a in release.get("assets", []) if APK_RE.search(a.get("name", ""))]


def sha(asset: dict) -> str | None:
    digest = (asset.get("digest") or "").lower()
    if digest.startswith("sha256:"):
        digest = digest[7:]
    return digest if SHA_RE.match(digest) else None


def date_cn(value: str | None) -> str:
    if not value:
        return "未记录"
    try:
        return dt.datetime.fromisoformat(value.replace("Z", "+00:00")).astimezone(TZ).strftime("%Y-%m-%d %H:%M")
    except ValueError:
        return value


def fetch_latest_tag(repo: str, cwd: Path) -> str | None:
    """GitHub REST 的 release 列表不带 isLatest，单独取 /releases/latest。"""
    try:
        out = run(["gh", "api", f"repos/{repo}/releases/latest", "--jq", ".tag_name"], cwd)
        return out.strip() or None
    except SystemExit:
        return None


def render(releases: list[dict], commits: dict[str, str], repo: str, latest: str | None = None) -> str:
    lines = [BEGIN,
             "| Release tag | 发布（+08） | 类型 | Tag 提交 | APK 资产（名称 / 大小 / SHA-256） |",
             "| --- | --- | --- | --- | --- |"]
    for r in releases:
        tag = r["tag_name"]
        is_latest = r.get("isLatest") if r.get("isLatest") is not None else tag == latest
        kind = "Latest" if is_latest else ("Pre-release" if r.get("prerelease") else "Release")
        assets = []
        for a in apks(r):
            size = a.get("size")
            assets.append(f"`{a.get('name')}`<br>{size:,} B<br>" + (f"`{sha(a)}`" if sha(a) else "未记录（无 digest）"))
        lines.append("| [`{t}`](https://github.com/{repo}/releases/tag/{t}) | {d} | {k} | `{c}` | {a} |".format(
            t=tag, repo=repo, d=date_cn(r.get("published_at")), k=kind,
            c=(commits.get(tag) or "未记录")[:7], a="<br>".join(assets) or "—"))
    lines.append(END)
    return "\n".join(lines)


def block_of(text: str) -> str | None:
    i = text.find(BEGIN)
    if i < 0:
        return None
    j = text.find(END, i)
    return text[i:j + len(END)] if j >= 0 else None


def main(argv):
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--repo", default=REPO)
    ap.add_argument("--root", default=None)
    ap.add_argument("--doc", default=None)
    ap.add_argument("doc_pos", nargs="?", default=None, help="同 --doc（兼容 positional 写法）")
    ap.add_argument("--from-json", default=None)
    g = ap.add_mutually_exclusive_group()
    g.add_argument("--check", action="store_true")
    g.add_argument("--diff", action="store_true")
    g.add_argument("--write", action="store_true")
    g.add_argument("--json", action="store_true")
    args = ap.parse_args(argv)

    root_dir = Path(args.root).resolve() if args.root else root()
    doc_arg = args.doc or args.doc_pos or DOC
    doc = Path(doc_arg) if Path(doc_arg).is_absolute() else root_dir / doc_arg
    releases = [r for r in load(args.repo, root_dir, args.from_json) if apks(r) and r.get("tag_name")]
    if not releases:
        raise SystemExit("ERROR: 没有含 APK 资产的 Release")
    releases.sort(key=lambda r: (r.get("published_at") or "", r["tag_name"]), reverse=True)
    latest = None if args.from_json else fetch_latest_tag(args.repo, root_dir)
    block = render(releases, tag_commits(root_dir), args.repo, latest)

    if args.json:
        print(json.dumps([{"tag": r["tag_name"], "publishedAt": r.get("published_at"),
                           "isLatest": bool(r.get("isLatest")), "assets": apks(r)} for r in releases],
                         ensure_ascii=False, indent=2))
        return 0
    text = doc.read_text(encoding="utf-8")
    current = block_of(text)
    if current is None:
        raise SystemExit(f"ERROR: {doc} 缺少自动生成块标记")
    if args.write:
        doc.write_text(text.replace(current, block, 1), encoding="utf-8", newline="\n")
        print(f"已更新 {doc}（{len(releases)} 条 Release）")
        return 0
    if args.check:
        if current == block:
            print(f"OK {doc}: 自动生成块一致（{len(releases)} 条 Release）")
            return 0
        print(f"FAIL {doc}: 自动生成块已漂移", file=sys.stderr)
        return 1
    if args.diff:
        diff = list(difflib.unified_diff(current.splitlines(), block.splitlines(),
                                         fromfile="当前", tofile="脚本生成", lineterm=""))
        print("\n".join(diff) if diff else "OK: 无差异")
        return 1 if diff else 0
    print(block)
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
