#!/usr/bin/env python3
"""Normalize a Fcitx5 for Android backup ZIP name to `device + version`.

The app (98, `ModularBackupExport.chooseSaveLocation`) exports:

    fcitx5-user-data_<device>_v<versionName>_<yyyy-MM-ddTHH:mm:ssZ>.zip

That name contains `:`, which Windows cannot store. This tool therefore has two
forms:

* **app style** — exactly what the Android save-as dialog suggests (with `:`);
* **portable**  — same fields, timestamp compacted to `<YYYYMMDDTHHMMSSZ>`,
  safe on Windows and in archives.

`--check` accepts either form; `--apply` renames to the portable form (so the
command works on Windows). It never edits the archive or the app.

Usage
-----
    python tools/backup/verify_backup_name.py --file backup.zip --device Pixel-8
    python tools/backup/verify_backup_name.py --file backup.zip --device Pixel-8 --apply
    python tools/backup/verify_backup_name.py --file backup.zip --check
    python tools/backup/verify_backup_name.py --file backup.zip --check --json

Exit codes: 0 ok, 1 mismatch/invalid, 2 unreadable archive.
"""

from __future__ import annotations

import argparse
import datetime as dt
import json
import re
import sys
import zipfile
from pathlib import Path

MANIFEST = "manifest.json"
MANIFEST_LIMIT = 2 * 1024 * 1024
PACKAGE = "org.fcitx.fcitx5.android"
SLUG_RE = re.compile(r"[^A-Za-z0-9._-]+")
APP_NAME_RE = re.compile(
    r"^fcitx5-user-data_(?P<device>[A-Za-z0-9._-]{1,24})_v(?P<version>[A-Za-z0-9._-]{1,16})_"
    r"(?P<stamp>\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z)\.zip$")
PORTABLE_NAME_RE = re.compile(
    r"^fcitx5-user-data_(?P<device>[A-Za-z0-9._-]{1,24})_v(?P<version>[A-Za-z0-9._-]{1,16})_"
    r"(?P<stamp>\d{8}T\d{6}Z)\.zip$")


def sanitize_device(value: str) -> str:
    text = SLUG_RE.sub("-", value.strip()).strip(".-_")
    text = re.sub(r"-{2,}", "-", text)
    return (text or "unknown-device")[:24]


def read_manifest(path: Path) -> dict:
    try:
        with zipfile.ZipFile(path) as zf:
            info = zf.getinfo(MANIFEST)
            if info.file_size > MANIFEST_LIMIT:
                raise ValueError("manifest.json 超过 2 MiB")
            raw = zf.read(MANIFEST)
    except KeyError:
        raise ValueError("ZIP 中没有 manifest.json（可能是旧版 UserDataManager 备份）")
    except zipfile.BadZipFile:
        raise ValueError("不是有效的 ZIP")
    try:
        data = json.loads(raw.decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError):
        raise ValueError("manifest.json 不是 UTF-8 JSON")
    if not isinstance(data, dict):
        raise ValueError("manifest.json 顶层不是对象")
    schema = data.get("schemaVersion")
    if schema != 1:
        raise ValueError(f"不支持的备份 schemaVersion={schema!r}（当前只支持 1）")
    meta = data.get("metadata")
    if not isinstance(meta, dict):
        raise ValueError("manifest.json 缺少 metadata")
    for key in ("applicationId", "versionName", "versionCode", "exportedAt"):
        if key not in meta:
            raise ValueError(f"metadata 缺少 {key}")
    if meta["applicationId"] != PACKAGE:
        raise ValueError(f"包名不是 {PACKAGE}: {meta['applicationId']!r}")
    if not isinstance(meta["versionCode"], int) or meta["versionCode"] <= 0:
        raise ValueError("versionCode 必须是正整数")
    if not isinstance(meta["exportedAt"], int) or meta["exportedAt"] < 0:
        raise ValueError("exportedAt 必须是非负毫秒时间戳")
    return data


def canonical_name(manifest: dict, device: str, portable: bool = True) -> str:
    meta = manifest["metadata"]
    stamp = dt.datetime.fromtimestamp(meta["exportedAt"] / 1000, tz=dt.timezone.utc)
    version = SLUG_RE.sub("-", str(meta["versionName"]))[:16] or "unknown"
    pattern = "%Y%m%dT%H%M%SZ" if portable else "%Y-%m-%dT%H:%M:%SZ"
    return (f"fcitx5-user-data_{sanitize_device(device)}_v{version}_"
            f"{stamp.strftime(pattern)}.zip")


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--file", type=Path, required=True, help="备份 .zip")
    ap.add_argument("--device", help="设备名（Build.MODEL），用于文件名；--check 时可省略")
    ap.add_argument("--apply", action="store_true", help="真正重命名；默认只打印")
    ap.add_argument("--check", action="store_true", help="只校验现有文件名是否符合规范")
    ap.add_argument("--json", action="store_true")
    args = ap.parse_args()

    path = args.file.expanduser().resolve()
    if not path.is_file():
        print(f"ERROR: 文件不存在: {path}", file=sys.stderr)
        return 2
    try:
        manifest = read_manifest(path)
    except ValueError as e:
        print(f"ERROR: {e}", file=sys.stderr)
        return 2

    m = APP_NAME_RE.match(path.name) or PORTABLE_NAME_RE.match(path.name)
    device = args.device or (m.group("device") if m else None)
    if not device:
        print("ERROR: 需要 --device（或文件名已包含设备名）来生成规范名", file=sys.stderr)
        return 1
    portable = canonical_name(manifest, device, portable=True)
    app_style = canonical_name(manifest, device, portable=False)
    matches = path.name in (portable, app_style)
    info = {
        "file": str(path),
        "manifestSchema": manifest["schemaVersion"],
        "versionName": manifest["metadata"]["versionName"],
        "versionCode": manifest["metadata"]["versionCode"],
        "device": sanitize_device(device),
        "portable": portable,
        "appStyle": app_style,
        "matches": matches,
    }

    if args.check:
        if args.json:
            print(json.dumps(info, ensure_ascii=False, indent=2))
        else:
            print(f"文件       : {path.name}")
            print(f"规范名     : {portable}")
            print(f"App 风格   : {app_style}")
            print("结果       : " + ("符合" if matches else "不符合（用 --device 生成新名，或 --apply 重命名）"))
        return 0 if matches else 1

    if args.json:
        print(json.dumps(info, ensure_ascii=False, indent=2))
    else:
        print(f"文件       : {path}")
        print(f"版本       : {manifest['metadata']['versionName']} ({manifest['metadata']['versionCode']})")
        print(f"规范名     : {portable}")
        print(f"App 风格   : {app_style}")
    if matches:
        print("已经是规范名，无需修改。")
        return 0

    target = path.with_name(portable)
    if target.exists():
        print(f"ERROR: 目标已存在，拒绝覆盖: {target}", file=sys.stderr)
        return 1
    if not args.apply:
        print(f"DRY-RUN    : 将重命名为 {target.name}（加 --apply 执行）")
        return 0
    path.rename(target)
    print(f"已重命名   : {target.name}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
