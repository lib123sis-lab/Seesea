#!/usr/bin/env python3
"""Check version and release-ledger consistency (N3 ledger part).

Sources of truth
----------------
* ``gradle.properties`` -> ``buildVersionName`` (the version being built)
* ``build-logic/convention/src/main/kotlin/Versions.kt`` -> ``baseVersionCode``
  and ``baseVersionName`` (the code base; arm64 code is ``base * 10 + 2``)
* the latest GitHub Release (read through ``gh``, never modified)
* the ``## 当前 Latest`` table in ``docs/RELEASES.md``
* the top of ``CHANGELOG.md``

The script fails on a real mismatch and warns when a stale-but-explainable
state is detected (for example, a release tag that is not fetched locally).

Usage
-----
    python tools/release/check_versions.py
    python tools/release/check_versions.py --skip-network
    python tools/release/check_versions.py --json
"""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
from pathlib import Path

DEFAULT_REPO = "lib123sis-lab/fcitx5-android-private"
TAG_RE = re.compile(r"v(\d+\.\d+\.\d+)-(\d+)")
APK_RE = re.compile(r"([A-Za-z0-9_.-]+\.apk)")
SIZE_RE = re.compile(r"(\d{1,3}(?:,\d{3}){2,})\s*B")
SHA_RE = re.compile(r"\b([0-9a-f]{64})\b")
VERSION_NAME_RE = re.compile(r"versionName\s*[`·:：]*\s*([0-9]+\.[0-9]+\.[0-9]+)")
VERSION_CODE_RE = re.compile(r"versionCode\s*[`·:：]*\s*(\d+)")
BUILD_COMMIT_RE = re.compile(r"构建提交\s*[`·:：]*\s*([0-9a-f]{7,40})")


class CheckError(RuntimeError):
    pass


def root_dir() -> Path:
    return Path(__file__).resolve().parents[2]


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8", errors="replace")


def run(cmd: list[str], cwd: Path) -> str:
    try:
        proc = subprocess.run(
            cmd,
            cwd=str(cwd),
            text=True,
            encoding="utf-8",
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            timeout=60,
            check=False,
        )
    except FileNotFoundError as exc:
        raise CheckError(f"找不到命令 {cmd[0]}: {exc}") from exc
    except subprocess.TimeoutExpired as exc:
        raise CheckError(f"命令超时: {' '.join(cmd)}") from exc
    if proc.returncode != 0:
        raise CheckError(f"命令失败 ({proc.returncode}): {' '.join(cmd)}\n{proc.stderr.strip()}")
    return proc.stdout


def find_gradle_version(root: Path) -> tuple[str, int]:
    text = read(root / "gradle.properties")
    match = re.search(r"^\s*buildVersionName\s*=\s*([0-9.]+)\s*$", text, re.MULTILINE)
    if not match:
        raise CheckError("gradle.properties 缺少 buildVersionName")
    line_no = text[: match.start()].count("\n") + 1
    return match.group(1), line_no


def find_base_versions(root: Path) -> tuple[int, str, int]:
    path = root / "build-logic/convention/src/main/kotlin/Versions.kt"
    text = read(path)
    code = re.search(r"baseVersionCode\s*=\s*(\d+)", text)
    name = re.search(r"baseVersionName\s*=\s*\"([0-9.]+)\"", text)
    if not code or not name:
        raise CheckError(f"{path} 缺少 baseVersionCode / baseVersionName")
    return int(code.group(1)), name.group(1), text[: code.start()].count("\n") + 1


def latest_release(root: Path, repo: str, skip_network: bool) -> dict | None:
    if skip_network:
        return None
    raw = run(["gh", "api", f"repos/{repo}/releases/latest"], root)
    return json.loads(raw)


def local_tag_exists(root: Path, tag: str) -> bool:
    try:
        run(["git", "rev-parse", "--verify", f"refs/tags/{tag}"], root)
        return True
    except CheckError:
        return False


def tag_is_ancestor(root: Path, tag: str) -> bool:
    try:
        run(["git", "merge-base", "--is-ancestor", tag, "HEAD"], root)
        return True
    except CheckError:
        return False


def latest_section(releases_text: str) -> str:
    marker = "## 当前 Latest"
    start = releases_text.find(marker)
    if start < 0:
        raise CheckError("docs/RELEASES.md 找不到「## 当前 Latest」")
    rest = releases_text[start + len(marker) :]
    end = rest.find("\n## ")
    return rest if end < 0 else rest[:end]


def parse_ledger(text: str) -> dict:
    section = latest_section(text)
    data: dict = {"raw": section}
    match = TAG_RE.search(section)
    data["tag"] = match.group(0) if match else None
    match = APK_RE.search(section)
    data["apk"] = match.group(1) if match else None
    match = SIZE_RE.search(section)
    data["size"] = int(match.group(1).replace(",", "")) if match else None
    match = SHA_RE.search(section)
    data["sha256"] = match.group(1) if match else None
    match = VERSION_NAME_RE.search(section)
    data["versionName"] = match.group(1) if match else None
    match = VERSION_CODE_RE.search(section)
    data["versionCode"] = int(match.group(1)) if match else None
    match = BUILD_COMMIT_RE.search(section)
    data["commit"] = match.group(1) if match else None
    return data


def changelog_mentions(root: Path, version_name: str, tag: str | None) -> bool:
    path = root / "CHANGELOG.md"
    head = "\n".join(read(path).splitlines()[:80])
    return version_name in head or bool(tag and tag in head)


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--root", default=None)
    parser.add_argument("--repo", default=DEFAULT_REPO)
    parser.add_argument("--skip-network", action="store_true", help="不访问 GitHub，只做本地/台账检查")
    parser.add_argument("--json", action="store_true")
    args = parser.parse_args(argv)

    root = Path(args.root).resolve() if args.root else root_dir()
    errors: list[str] = []
    warnings: list[str] = []
    checks: list[dict] = []

    def check(name: str, ok: bool, expected: object, actual: object) -> None:
        checks.append({"name": name, "ok": ok, "expected": expected, "actual": actual})
        if not ok:
            errors.append(f"{name}: 期望 {expected!r}，实际 {actual!r}")

    build_name, build_line = find_gradle_version(root)
    base_code, base_name, base_line = find_base_versions(root)
    arm64_code = base_code * 10 + 2
    print(f"buildVersionName = {build_name} (gradle.properties:{build_line})")
    print(f"baseVersionCode = {base_code}, baseVersionName = {base_name} (Versions.kt:{base_line})")
    print(f"expected arm64 versionCode = {arm64_code}")

    ledger_text = read(root / "docs/RELEASES.md")
    ledger = parse_ledger(ledger_text)
    check("RELEASES 版本名", ledger["versionName"] == build_name, build_name, ledger["versionName"])
    check("RELEASES 版本号", ledger["versionCode"] == arm64_code, arm64_code, ledger["versionCode"])

    release = latest_release(root, args.repo, args.skip_network)
    latest_tag = ledger["tag"]
    if release:
        gh_tag = release.get("tag_name")
        check("RELEASES tag == GitHub Latest", latest_tag == gh_tag, gh_tag, latest_tag)
        assets = [a for a in release.get("assets", []) if a.get("name", "").lower().endswith(".apk")]
        apk = assets[0] if assets else None
        if apk:
            check("APK 文件名", ledger["apk"] == apk.get("name"), apk.get("name"), ledger["apk"])
            check("APK 大小", ledger["size"] == apk.get("size"), apk.get("size"), ledger["size"])
            digest = (apk.get("digest") or "").lower()
            if digest.startswith("sha256:"):
                digest = digest[len("sha256:") :]
            check("APK SHA-256", ledger["sha256"] == digest, digest, ledger["sha256"])
        else:
            errors.append("GitHub Latest 没有 APK 资产")
        tag_match = TAG_RE.fullmatch(gh_tag or "")
        if tag_match:
            check("tag 版本名", tag_match.group(1) == build_name, build_name, tag_match.group(1))
            check("tag 版本号", int(tag_match.group(2)) == arm64_code, arm64_code, int(tag_match.group(2)))
        else:
            warnings.append(f"GitHub Latest tag 不是 vX.Y.Z-code 形式: {gh_tag}")
        if latest_tag:
            if not local_tag_exists(root, latest_tag):
                warnings.append(f"本地没有 tag {latest_tag}（CI 浅克隆正常；打 tag 前请先 fetch）")
            elif not tag_is_ancestor(root, latest_tag):
                warnings.append(f"tag {latest_tag} 不是 HEAD 的祖先，可能发布自另一条提交线")
    else:
        print("跳过 GitHub 检查（--skip-network）")

    if not changelog_mentions(root, build_name, latest_tag):
        warnings.append(f"CHANGELOG.md 顶部 80 行未提到 {build_name} 或 {latest_tag}")
    else:
        print(f"CHANGELOG.md 顶部提到当前版本 {build_name}")

    if args.json:
        print(json.dumps({"checks": checks, "errors": errors, "warnings": warnings}, ensure_ascii=False, indent=2))
    else:
        for item in checks:
            print(("OK   " if item["ok"] else "FAIL ") + item["name"])
        for warning in warnings:
            print(f"WARN {warning}")
        for error in errors:
            print(f"FAIL {error}", file=sys.stderr)
        print(f"\n{len(checks)} check(s), {len(errors)} error(s), {len(warnings)} warning(s)")

    return 1 if errors else 0


if __name__ == "__main__":
    try:
        raise SystemExit(main(sys.argv[1:]))
    except CheckError as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        raise SystemExit(2)
