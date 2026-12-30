#!/usr/bin/env python3
r"""Upload one already-built APK to the public mirror release. Never publishes a release.

The public mirror (`lib123sis-lab/penguin-clipboard-sync`) carries the Android APK
next to the Windows client. This script only *uploads assets* to an existing
release tag; it never calls `gh release create/edit/delete`.

Safety model
------------
* dry-run by default: prints the exact `gh release upload` argv and exits 0;
* `--apply` is required to upload;
* the private release for `v<versionName>-<versionCode>` must contain an APK with
  the same SHA-256 as the local file (override with `--skip-private-check`);
* uploading over an existing asset requires `--clobber` (GitHub deletes the old
  asset first, so the preflight must be complete before this flag is used);
* after upload the asset name, size and digest are read back from the GitHub API.

Argument-error reproduction
---------------------------
`gh release upload` takes exactly two positional arguments (tag + at least one
file). Flags such as `--repo`/`--clobber` do not replace a missing file. The
errors reproduced on gh 2.103.3 (2026-11-14) were:

    $ gh release upload --repo OWNER/REPO v0.6.4
    requires at least 2 arg(s), only received 1

    $ gh release upload v0.6.4 C:\missing\app.apk
    no matches found for `C:\missing\app.apk`

The fix is to pass every argv element separately (never build one shell string)
and to pass the tag and file as the two positionals. `--reproduce-arg-errors`
runs both commands without an upload so the failure is repeatable.

Usage
-----
    python tools/release/publish_public_apk.py --apk out/app.apk
    python tools/release/publish_public_apk.py --apk out/app.apk --apply

    # Re-upload an existing asset after a failed/partial release (destructive):
    python tools/release/publish_public_apk.py --apk out/app.apk --clobber --apply

    # Reproduce the historical argument errors (no upload):
    python tools/release/publish_public_apk.py --reproduce-arg-errors
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

PUBLIC_REPO = "lib123sis-lab/penguin-clipboard-sync"
PRIVATE_REPO = os.environ.get("SEESEA_PRIVATE_REPO")
PUBLIC_TAG_RE = re.compile(r"^v\d+\.\d+\.\d+$")
HEX64 = re.compile(r"^[0-9a-f]{64}$")
VERSION_RE = re.compile(r"^buildVersionName\s*=\s*(\S+)\s*$", re.M)
BASE_CODE_RE = re.compile(r"baseVersionCode\s*=\s*(\d+)")
VERSION_CODE_RE = re.compile(r"baseVersionName\s*=\s*\"([^\"]+)\"")


def repo_root() -> Path:
    return Path(__file__).resolve().parents[2]


def fail(message: str, code: int = 1) -> "NoReturn":
    print(f"ERROR: {message}", file=sys.stderr)
    raise SystemExit(code)


def run(cmd: list[str], cwd: Path, timeout: int = 180) -> subprocess.CompletedProcess:
    try:
        return subprocess.run(cmd, cwd=str(cwd), text=True, encoding="utf-8",
                              stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                              timeout=timeout, check=False)
    except FileNotFoundError:
        fail(f"命令不存在: {cmd[0]}（需要 git/gh 在 PATH）")
    except subprocess.TimeoutExpired:
        fail(f"命令超时: {' '.join(cmd)}")


def gh_json(args: list[str], cwd: Path) -> dict:
    p = run(["gh", "api", *args], cwd)
    if p.returncode:
        fail(f"gh api 失败: {' '.join(args)}\n{p.stderr.strip()}")
    try:
        return json.loads(p.stdout)
    except json.JSONDecodeError:
        fail(f"gh api 返回不是 JSON: {' '.join(args)}")


def read_versions(root: Path) -> tuple[str, int, int]:
    gradle = root / "gradle.properties"
    versions = root / "build-logic/convention/src/main/kotlin/Versions.kt"
    if not gradle.is_file() or not versions.is_file():
        fail("找不到 gradle.properties 或 Versions.kt")
    m = VERSION_RE.search(gradle.read_text(encoding="utf-8"))
    if not m:
        fail("gradle.properties 中没有 buildVersionName")
    version_name = m.group(1)
    text = versions.read_text(encoding="utf-8")
    b = BASE_CODE_RE.search(text)
    if not b:
        fail("Versions.kt 中没有 baseVersionCode")
    base = int(b.group(1))
    # Versions.calculateVersionCode: arm64-v8a -> *10 + 2.
    return version_name, base * 10 + 2, base


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def human(n: int) -> str:
    return f"{n:,} B"


def parse_sidecar(path: Path) -> str | None:
    if not path.is_file():
        return None
    text = path.read_text(encoding="utf-8", errors="replace").strip().split()
    if not text or not HEX64.match(text[0].lower()):
        return None
    return text[0].lower()


def asset_by_name(assets: list[dict], name: str) -> dict | None:
    return next((a for a in assets if a.get("name") == name), None)


def asset_digest(asset: dict) -> str | None:
    digest = asset.get("digest") or ""
    return digest[7:].lower() if digest.startswith("sha256:") else None


def gh_release(repo: str, tag: str, cwd: Path) -> dict:
    p = run(["gh", "release", "view", tag, "--repo", repo,
             "--json", "tagName,name,publishedAt,isPrerelease,assets"], cwd)
    if p.returncode:
        fail(f"读取 Release 失败: {repo} {tag}\n{p.stderr.strip()}")
    try:
        return json.loads(p.stdout)
    except json.JSONDecodeError:
        fail(f"Release JSON 解析失败: {repo} {tag}")


def reproduce_arg_errors(root: Path, repo: str, tag: str) -> int:
    """Run the two safe failing invocations; both must fail before upload."""
    checks = [
        (["gh", "release", "upload", "--repo", repo, tag],
         "requires at least 2 arg(s), only received 1"),
        (["gh", "release", "upload", tag, str(root / "__missing_apk__.apk")],
         "no matches found"),
    ]
    ok = True
    for cmd, needle in checks:
        p = run(cmd, root)
        text = (p.stdout + p.stderr).strip()
        hit = p.returncode != 0 and needle in text
        print(("OK  " if hit else "FAIL") + " " + " ".join(cmd))
        print("     " + (text.splitlines()[0] if text else f"exit={p.returncode}"))
        ok = ok and hit
    return 0 if ok else 1


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--apk", type=Path, help="本地已构建 APK")
    ap.add_argument("--tag", help="公开仓 Release tag，默认 v<buildVersionName>")
    ap.add_argument("--repo", default=PUBLIC_REPO, help=f"公开仓，默认 {PUBLIC_REPO}")
    ap.add_argument("--asset-name", help="上传后的资产名，默认 fcitx5-<ver>-<code>-arm64-debug.apk")
    ap.add_argument("--sidecar", type=Path, help="SHA-256 文件，默认 <apk>.sha256；缺失时可用 --write-sidecar 生成")
    ap.add_argument("--write-sidecar", action="store_true", help="本地 .sha256 缺失时生成")
    ap.add_argument("--expect-sha256", help="预期 SHA-256；不一致则失败")
    ap.add_argument("--clobber", action="store_true", help="同名声明的资产已存在时允许覆盖（会先删除旧资产）")
    ap.add_argument("--force", action="store_true", help="内容相同也重新上传")
    ap.add_argument("--skip-private-check", action="store_true", help="跳过私有仓同摘要校验")
    ap.add_argument("--deep-verify", action="store_true", help="上传后下载资产并重算 SHA-256（慢）")
    ap.add_argument("--json", action="store_true", help="输出机器可读结果")
    ap.add_argument("--reproduce-arg-errors", action="store_true", help="只复现 gh 参数报错，不上传")
    ap.add_argument("--apply", action="store_true", help="真正上传；默认只做 dry-run")
    args = ap.parse_args()

    root = repo_root()
    repo = args.repo
    try:
        version_name, version_code, base_code = read_versions(root)
    except SystemExit:
        raise
    tag = args.tag or f"v{version_name}"
    asset_name = args.asset_name or f"fcitx5-{version_name}-{version_code}-arm64-debug.apk"

    if args.reproduce_arg_errors:
        return reproduce_arg_errors(root, repo, tag)

    if not args.apk:
        fail("缺少 --apk（或用 --reproduce-arg-errors 只复现参数错误）")
    apk = args.apk.expanduser().resolve()
    if not apk.is_file():
        fail(f"APK 不存在: {apk}")
    if apk.stat().st_size <= 0:
        fail(f"APK 为空: {apk}")

    digest = sha256_file(apk)
    if args.expect_sha256 and digest != args.expect_sha256.lower():
        fail(f"SHA-256 不符: 本地 {digest} != 期望 {args.expect_sha256.lower()}")
    print(f"APK      : {apk}")
    print(f"大小     : {human(apk.stat().st_size)}")
    print(f"SHA-256  : {digest}")
    print(f"版本     : {version_name} / versionCode {version_code} (base {base_code})")
    print(f"目标     : {repo} @ {tag} -> {asset_name}")
    print(f"模式     : {'APPLY（会修改公开仓资产）' if args.apply else 'DRY-RUN（不上传）'}")

    sidecar = args.sidecar.expanduser().resolve() if args.sidecar else apk.with_name(apk.name + ".sha256")
    side_digest = parse_sidecar(sidecar)
    if side_digest and side_digest != digest:
        fail(f".sha256 内容与本文件不符: {sidecar} -> {side_digest}")
    if not sidecar.is_file():
        if args.write_sidecar:
            sidecar.write_text(f"{digest}  {asset_name}\n", encoding="utf-8")
            print(f"已生成   : {sidecar}")
        else:
            fail(f"缺少 SHA-256 文件: {sidecar}（加 --write-sidecar 生成）")

    if not PUBLIC_TAG_RE.match(tag):
        fail(f"公开仓 tag 应为 vX.Y.Z: {tag}")

    # gh must be authenticated before any release call.
    auth = run(["gh", "auth", "status"], root)
    if auth.returncode:
        fail("gh 未登录或无权限；先运行 gh auth status")

    public = gh_release(repo, tag, root)
    print(f"Release  : {public.get('name') or tag}  published={public.get('publishedAt')}  prerelease={public.get('isPrerelease')}")
    assets = public.get("assets") or []
    existing = asset_by_name(assets, asset_name)
    if existing:
        old_digest = asset_digest(existing)
        print(f"同名资产 : 已存在 {existing.get('size')} B digest={old_digest or '未提供'}")
        if old_digest == digest and not args.force:
            print("内容相同，无需上传（用 --force 可强制重传）。")
            return 0
        if not args.clobber:
            fail("资产已存在且内容不同；确认要覆盖时加 --clobber（GitHub 会先删旧资产）")
    else:
        print("同名资产 : 不存在（首次上传）")

    # The public mirror must receive the same bytes that the private release tested.
    private_tag = f"v{version_name}-{version_code}"
    if not args.skip_private_check:
        try:
            if not PRIVATE_REPO:
                raise ValueError("Set SEESEA_PRIVATE_REPO to verify the private release")
            private = gh_release(PRIVATE_REPO, private_tag, root)
        except SystemExit as e:
            fail(f"私有仓 Release {private_tag} 读取失败；如确认要跳过，加 --skip-private-check\n{e}")
        private_assets = private.get("assets") or []
        match = next((a for a in private_assets
                      if a.get("name", "").endswith(".apk") and asset_digest(a) == digest), None)
        if not match:
            digits = ", ".join(f"{a.get('name')}:{asset_digest(a) or '?'}" for a in private_assets if a.get("name", "").endswith(".apk"))
            fail(f"私有仓 {private_tag} 没有与本地 APK 相同 SHA-256 的资产；已有: {digits or '无'}"
                 "（如确认跳过，加 --skip-private-check）")
        print(f"私有仓   : {private_tag} 资产 {match.get('name')} 摘要一致")

    # Upload under the canonical name even when the local file has another name.
    staging: tempfile.TemporaryDirectory | None = None
    upload_apk = apk
    upload_sidecar = sidecar
    if apk.name != asset_name or sidecar.name != asset_name + ".sha256":
        staging = tempfile.TemporaryDirectory(prefix="publish-public-")
        tmp = Path(staging.name)
        upload_apk = tmp / asset_name
        try:
            os.link(apk, upload_apk)
        except OSError:
            shutil.copy2(apk, upload_apk)
        upload_sidecar = tmp / (asset_name + ".sha256")
        upload_sidecar.write_text(f"{digest}  {asset_name}\n", encoding="utf-8")

    upload = ["gh", "release", "upload", tag, str(upload_apk), str(upload_sidecar),
              "--repo", repo]
    if args.clobber and existing:
        upload.append("--clobber")
    print("命令     : " + " ".join(upload))
    if not args.apply:
        print("DRY-RUN 完成；确认无误后加 --apply。")
        if staging:
            staging.cleanup()
        return 0

    p = run(upload, root, timeout=1800)
    if p.returncode:
        fail(f"上传失败 ({p.returncode})\n{p.stdout.strip()}\n{p.stderr.strip()}")
    print(p.stdout.strip() or "gh release upload: ok")

    # Read back the asset metadata rather than trusting the upload exit code.
    verified = gh_release(repo, tag, root)
    got = asset_by_name(verified.get("assets") or [], asset_name)
    if not got:
        fail(f"上传后未找到资产 {asset_name}")
    got_digest = asset_digest(got)
    if got.get("size") != apk.stat().st_size:
        fail(f"上传后大小不符: {got.get('size')} != {apk.stat().st_size}")
    if got_digest and got_digest != digest:
        fail(f"上传后摘要不符: {got_digest} != {digest}")
    print(f"校验通过 : {got.get('name')} {got.get('size')} B digest={got_digest or '未提供'}")

    if args.deep_verify:
        with tempfile.TemporaryDirectory(prefix="verify-public-") as tmpdir:
            dl = run(["gh", "release", "download", tag, "--repo", repo,
                      "--pattern", asset_name, "--dir", tmpdir, "--clobber"], root, timeout=1800)
            if dl.returncode:
                fail(f"下载校验失败: {dl.stderr.strip()}")
            downloaded = Path(tmpdir) / asset_name
            if sha256_file(downloaded) != digest:
                fail("下载后的 SHA-256 与本地不一致")
            print("深度校验 : 下载 SHA-256 一致")

    print(f"完成     : https://github.com/{repo}/releases/tag/{tag}")
    if staging:
        staging.cleanup()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
