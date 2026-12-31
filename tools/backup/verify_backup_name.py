#!/usr/bin/env python3
"""Check or rename an exported Seesea backup ZIP without changing its contents.

    python tools/backup/verify_backup_name.py --file backup.zip
    python tools/backup/verify_backup_name.py --file backup.zip --check --json
    python tools/backup/verify_backup_name.py --file backup.zip --apply

Exit codes: 0 success, 1 name mismatch or rename refused, 2 invalid input.
"""

from __future__ import annotations

import argparse
import json
import os
from pathlib import Path
import sys
import zipfile
import zlib

ARCHIVE_NAME = "Seesea-user-data.zip"
MANIFEST = "manifest.json"
MANIFEST_LIMIT = 2 * 1024 * 1024
# Keep in sync with BackupSchema.compatiblePackage.
PACKAGES = ("seesea.ime", "seesea.ime.debug",
            "org.fcitx.fcitx5.android", "org.fcitx.fcitx5.android.debug")


class LegacyDelta(ValueError):
    """An old incremental ZIP still requires its parents to restore."""


def read_manifest(path: Path) -> dict:
    with zipfile.ZipFile(path) as zf:
        if "delta.json" in zf.namelist():
            raise LegacyDelta
        manifests = [entry for entry in zf.infolist() if entry.filename == MANIFEST]
        if len(manifests) != 1 or manifests[0].file_size > MANIFEST_LIMIT:
            raise ValueError("Invalid manifest")
        data = json.loads(zf.read(manifests[0]).decode("utf-8"))
    if (not isinstance(data, dict) or type(data.get("schemaVersion")) is not int
            or data["schemaVersion"] != 1):
        raise ValueError("Unsupported schema")
    meta = data.get("metadata")
    if not isinstance(meta, dict) or meta.get("applicationId") not in PACKAGES:
        raise ValueError("Unknown application")
    version = meta.get("versionName")
    if (not isinstance(version, str) or not version.strip() or len(version) > 64
            or type(meta.get("versionCode")) is not int or meta["versionCode"] <= 0
            or type(meta.get("exportedAt")) is not int or meta["exportedAt"] < 0):
        raise ValueError("Invalid version metadata")
    return data


def rename_without_overwrite(source: Path, target: Path) -> None:
    # A separate exists() check would race another export to the same directory.
    if os.name == "nt":
        source.rename(target)  # Windows refuses an existing destination.
    else:
        # POSIX rename replaces the target. Link first and fail closed if unsupported.
        os.link(source, target)
        source.unlink()


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--file", type=Path, required=True, help="已经导出的备份 ZIP")
    ap.add_argument("--device", help=argparse.SUPPRESS)  # Accepted for older scripts.
    ap.add_argument("--apply", action="store_true", help="在原目录重命名，拒绝覆盖")
    ap.add_argument("--check", action="store_true", help="只检查文件名是否符合当前规范")
    ap.add_argument("--json", action="store_true")
    args = ap.parse_args()

    path = args.file.expanduser()
    try:
        if path.is_symlink() or not path.is_file():
            raise ValueError("Expected a regular file")
        manifest = read_manifest(path)
    except LegacyDelta:
        print("旧增量包需要上级备份，请在 Seesea 恢复后重新导出完整包。", file=sys.stderr)
        return 2
    except (OSError, RuntimeError, ValueError, EOFError, zipfile.BadZipFile, zlib.error):
        print("无法读取受支持的 Seesea 备份清单，未重命名。", file=sys.stderr)
        return 2

    matches = path.name == ARCHIVE_NAME
    renamed = False
    if args.apply and not args.check and not matches:
        try:
            rename_without_overwrite(path, path.with_name(ARCHIVE_NAME))
            renamed = True
        except FileExistsError:
            print(f"已存在 {ARCHIVE_NAME}，拒绝覆盖。", file=sys.stderr)
            return 1
        except OSError:
            print("重命名未完成，请检查目标目录和文件权限。", file=sys.stderr)
            return 1

    if args.json:
        # Omit local paths, old filenames and device identifiers.
        print(json.dumps(dict(manifestSchema=manifest["schemaVersion"],
                              versionCode=manifest["metadata"]["versionCode"],
                              portable=ARCHIVE_NAME, appStyle=ARCHIVE_NAME,
                              matches=matches or renamed, renamed=renamed), indent=2))
    elif matches:
        print(f"文件名符合规范 {ARCHIVE_NAME}")
    elif renamed:
        print(f"已重命名为 {ARCHIVE_NAME}")
    elif args.check:
        print(f"文件名与当前规范 {ARCHIVE_NAME} 不符。")
    else:
        print(f"预览目标文件名 {ARCHIVE_NAME}，使用 --apply 执行。")
    return 1 if args.check and not matches else 0


if __name__ == "__main__":
    raise SystemExit(main())
