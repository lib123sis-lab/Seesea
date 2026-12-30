#!/usr/bin/env python3
# SPDX-License-Identifier: LGPL-2.1-or-later
"""Generate offline Gradle arguments or compare uncompressed APK contents. Never invokes Gradle."""
import argparse
import hashlib
import os
from pathlib import Path
import re
from zipfile import ZipFile


def gradle_args(timestamp_ms, commit="N/A", env=None):
    """One argument per line for PowerShell splatting or a Bash array."""
    env = os.environ if env is None else env
    if not re.fullmatch(r"[1-9]\d{12}", timestamp_ms, re.ASCII):
        raise ValueError("Use the same 13-digit BUILD_TIMESTAMP (milliseconds) for both builds")
    if not re.fullmatch(r"N/A|[0-9a-f]{40}|[0-9a-f]{64}", commit):
        raise ValueError("Use a full commit hash or N/A for an uncommitted snapshot")
    # Project.ep reads environment values before Gradle properties.
    for key, value in (("BUILD_TIMESTAMP", timestamp_ms), ("BUILD_COMMIT_HASH", commit)):
        if env.get(key, "").strip() and env[key] != value:
            raise ValueError(f"Conflicting environment override: {key}")
    if any(env.get(key, "").strip() for key in ("BUILD_VERSION_NAME", "BUILD_ABI")):
        raise ValueError("Use the version and ABI from the source tree")
    return [
        "--offline", "--no-daemon", "--no-build-cache", "--no-configuration-cache", "--no-watch-fs",
        "--no-parallel", "--max-workers=1", "--rerun-tasks",
        "-Dorg.gradle.jvmargs=-Xmx3072m -XX:ActiveProcessorCount=2 -XX:MaxMetaspaceSize=896m "
        "-Dfile.encoding=UTF-8 -XX:+UseParallelGC",
        "-Pkotlin.compiler.execution.strategy=in-process",
        # Cross-file property delegates compile differently if their owner comes from the classpath.
        "-Pkotlin.incremental=false", "-Pksp.incremental=false",
        f"-PbuildTimestamp={timestamp_ms}", f"-PbuildCommitHash={commit}", ":app:assembleRelease",
    ]


def payload(apk, exclude_support=False):
    entries = {}
    with ZipFile(apk) as archive:
        names = archive.namelist()
        if len(set(names)) != len(names):
            raise ValueError(f"Duplicate entries in {apk}")
        for name in sorted(names):
            if name.endswith("/") or re.fullmatch(r"META-INF/(?:MANIFEST\.MF|[^/]+\.(?:RSA|DSA|EC|SF))", name, re.I):
                continue
            if exclude_support and name.startswith("assets/support/"):
                continue
            digest = hashlib.sha256()
            with archive.open(name) as stream:
                while chunk := stream.read(1024 * 1024):
                    digest.update(chunk)
            entries[name] = digest.hexdigest()
    if not {"classes.dex", "AndroidManifest.xml"} <= entries.keys():
        raise ValueError(f"Not a Seesea APK: {apk}")
    return entries


def compare(left, right, exclude_support=False):
    if Path(left).samefile(right):
        raise ValueError("Choose two independent APKs")
    a, b = payload(left, exclude_support), payload(right, exclude_support)
    print("Checking SHA-256 of unpacked entries, excluding v1 signatures and archive layout.")
    if exclude_support:
        print("Excluded local assets/support/ by explicit request.")
    changes = [name for name in sorted(a.keys() | b.keys()) if a.get(name) != b.get(name)]
    for name in changes:
        print(name, a.get(name, "absent"), b.get(name, "absent"))
    if changes:
        raise ValueError(f"{len(changes)} changed or unpaired entries")
    print(f"Identical payload: {len(a)} entries including DEX and any baseline profiles.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    args = commands.add_parser("gradle-args")
    args.add_argument("--timestamp-ms", required=True)
    args.add_argument("--commit", default="N/A")
    diff = commands.add_parser("compare")
    diff.add_argument("left", type=Path)
    diff.add_argument("right", type=Path)
    diff.add_argument("--exclude-support", action="store_true")
    opts = parser.parse_args()
    try:
        if opts.command == "gradle-args":
            print(*gradle_args(opts.timestamp_ms, opts.commit), sep="\n")
        else:
            compare(opts.left, opts.right, opts.exclude_support)
    except ValueError as exc:
        parser.error(str(exc))
