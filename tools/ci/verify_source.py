#!/usr/bin/env python3
"""Verify that a fresh git checkout preserves essential precompiled artifacts.

Can run without Gradle/SDK or any network access; it is not an APK test.
"""
from pathlib import Path
import argparse
import re
import sys
import hashlib
import json
import io
import os
import shlex
import subprocess

ROOT=Path(__file__).resolve().parents[2]
ASSETS=ROOT/'app/src/main/assets'

def require(condition, message):
    if not condition:
        raise ValueError(message)


def git(*args, data=None):
    # Plumbing commands only. A partial clone must not silently fetch missing objects.
    return subprocess.check_output(
        ["git", "--no-optional-locks", *args], input=data, cwd=ROOT,
        env={**os.environ, "GIT_NO_LAZY_FETCH": "1", "GIT_TERMINAL_PROMPT": "0"},
    )


def source_manifest(path):
    hashes = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        match = re.fullmatch(r"([0-9a-f]{64})  (.+)", line)
        require(match, "Invalid SHA256SUMS.source record")
        digest, name = match.groups()
        require(name not in hashes, f"Duplicate source entry: {name}")
        hashes[name] = digest
    require(hashes, "Empty SHA256SUMS.source")
    return hashes


def export_files(snapshot):
    manifest = ROOT / "SHA256SUMS.source"
    if not (ROOT / ".git").exists():
        require(manifest.is_file(), "Standalone source archive needs SHA256SUMS.source")
        # Measure the actual extraction. Do not trust a manifest to choose which paths to read.
        names = {p.relative_to(ROOT).as_posix() for p in ROOT.rglob("*")
                 if (p.is_file() or p.is_symlink()) and p != manifest}
        return names, source_manifest(manifest)

    raw = git("ls-files", "-z", "--cached", "--others", "--exclude-standard")
    files = set(raw.decode().rstrip("\0").split("\0"))
    names = {name for name in files if (name in snapshot.FILES or name.startswith(snapshot.DIRECTORIES))
             and (ROOT / name).exists()}
    if manifest.is_file():
        names.add("README.md")
        return names, source_manifest(manifest)
    return names, None


def lfs_paths(names):
    if (ROOT / ".git").exists():
        data = ("\0".join(sorted(names)) + "\0").encode()
        attrs = git("check-attr", "-z", "--stdin", "filter", data=data).decode().rstrip("\0").split("\0")
        return {name for name, _, value in zip(*[iter(attrs)] * 3) if value == "lfs"}
    # The history-free source archive contains resolved files and root-level LFS rules.
    rules = [shlex.split(line) for line in (ROOT / ".gitattributes").read_text("utf-8").splitlines()]
    patterns = [row[0] for row in rules if "filter=lfs" in row[1:]]
    return {name for name in names if any(Path(name).match(pattern) for pattern in patterns)}


def check_lfs_head(paths, hashes, require_committed=False):
    """Compare resolved objects with the pointers present in HEAD. Do not claim remote coverage."""
    if require_committed:
        require((ROOT / ".git").exists(), "--require-committed needs a Git checkout")
    if not paths or not (ROOT / ".git").exists():
        return
    entries = git("ls-tree", "-rlz", "HEAD", "--", *sorted(paths)).decode().split("\0")
    pointers = {}
    committed = {}
    for entry in filter(None, entries):
        info, name = entry.split("\t", 1)
        _, kind, oid, size = info.split()
        require(kind == "blob" and int(size) <= 100_000_000, f"Invalid Git object: {name}")
        committed[name] = oid
        if int(size) <= 1024:
            pointers[name] = oid
    identified = set()
    stale = set()
    if pointers:
        batch = ("\n".join(pointers.values()) + "\n").encode()
        objects = io.BytesIO(git("cat-file", "--batch", data=batch))
        for name, oid in pointers.items():
            obj, kind, size = objects.readline().decode().split()
            require(obj == oid and kind == "blob", f"Missing Git object: {name}")
            pointer = objects.read(int(size))
            require(objects.read(1) == b"\n", "Malformed git cat-file response")
            if not pointer.startswith(b"version https://git-lfs.github.com/"):
                continue
            expected = f"version https://git-lfs.github.com/spec/v1\noid sha256:{hashes[name]}\nsize {(ROOT / name).stat().st_size}\n"
            identified.add(name)
            if pointer != expected.encode():
                stale.add(name)
    missing = paths - committed.keys()
    plain = sorted(committed.keys() - identified)
    print(f"LFS paths {len(paths)}, HEAD pointers matched {len(identified - stale)}, "
          f"regular blobs {len(plain)}, absent from HEAD {len(missing)}")
    for name in sorted(missing):
        print("Local LFS input absent from HEAD:", name)
    if require_committed and plain:
        # Some older assets predate the LFS rules. Hash only regular blobs in a single
        # read-only Git invocation. Resolved LFS models were already hashed above.
        local = git("hash-object", "--no-filters", "--", *plain).decode().splitlines()
        require(len(local) == len(plain), "Incomplete local Git object hashes")
        stale.update(name for name, oid in zip(plain, local) if oid != committed[name])
    for name in sorted(stale):
        print("Local asset differs from HEAD:", name)
    require(not stale and (not require_committed or not missing),
            f"HEAD asset mismatches: {len(missing)} missing, {len(stale)} changed")


def check_export_manifest(hashes, manifest, generated_readme):
    """Compare the working inputs with a specific export, including its synthetic README."""
    actual = dict(hashes)
    if generated_readme is not None:
        actual["README.md"] = hashlib.sha256(generated_readme).hexdigest()
    expected = source_manifest(manifest)
    missing = expected.keys() - actual.keys()
    added = actual.keys() - expected.keys()
    changed = {k for k in expected.keys() & actual.keys() if actual[k] != expected[k]}
    require(not (missing or added or changed),
            f"Export drift: {len(missing)} missing, {len(added)} added, {len(changed)} changed. "
            f"Examples: {sorted(missing | added | changed)[:12]}")
    print(f"Matched {len(actual)} source files against {manifest}")


def verify_seesea(app, versions, require_committed=False, against=None):
    sys.path.insert(0, str(ROOT / "tools"))
    from assets70 import audit as assets
    from release import source_snapshot as snapshot
    from release.check_versions import find_base_versions, find_gradle_version

    version = find_gradle_version(ROOT)[0]
    base = find_base_versions(ROOT)[0]
    require(re.fullmatch(r"\d+(?:\.\d+){1,2}", version) and base > 0, "Invalid Seesea version")
    require('abiFilters += "arm64-v8a"' in app and '"arm64-v8a" -> 2' in versions and
            "return baseVersionCode * 10 + abiId" in versions, "Unexpected ARM64 version mapping")
    print(f"Seesea seesea.ime {version} ({base * 10 + 2}), arm64-v8a", flush=True)
    names, expected = export_files(snapshot)
    required = snapshot.FILES | {
        "gradle/wrapper/gradle-wrapper.jar", "app/libs/onnxruntime-android-classes.jar",
        "tests/ci/test_candidate_replay.py", "tests/ci/test_bundled_payload.py",
        "tests/ci/test_source_inventory.py", "tests/ci/test_reproduce_apk.py",
        "tools/release/reproduce_apk.py",
        "app/libs/sherpa-onnx-classes-2.0.4.jar", "app/libs/bcprov-jdk18on-1.83.jar",
        "app/src/main/assets/usr/share/fcitx5/pinyin/dictionaries/bundled-all.dict",
        "app/src/main/assets/usr/share/libime/zh_CN.lm", "app/src/main/assets/handwriting/rec.onnx",
        "app/src/main/assets/voice/model-sensevoice.zip",
        "app/src/main/java/org/fcitx/fcitx5/android/input/calculator/CalculatorState.java",
        "app/src/main/java/org/fcitx/fcitx5/android/input/calculator/CalculatorWindow.kt",
    }
    require(not required - names, f"Missing source inputs: {sorted(required - names)}")
    require(any(n.startswith("tools/apk-local-maven/") and n.endswith(".aar") for n in names),
            "Local AAR missing")
    if expected is not None:
        require(names == expected.keys(), f"Source inventory mismatch: {sorted(names ^ expected.keys())[:12]}")
    lfs = lfs_paths(names)
    for name in sorted(names):
        path = ROOT / name
        require(not snapshot.PRIVATE.search(name) and path.is_file() and not path.is_symlink()
                and path.resolve().is_relative_to(ROOT), f"Private or unsafe source path: {name}")
        size = path.stat().st_size
        require(size or name not in required | lfs, f"Empty required file: {name}")
        require(size <= 100_000_000 or name in lfs, f"Large file outside LFS: {name}")
        if size <= 1024:
            require(not path.read_bytes().startswith(b"version https://git-lfs.github.com/"),
                    f"Unresolved LFS pointer: {name}")

    subprocess.run([sys.executable, "-B", str(ROOT / "tools/native70/audit.py")], cwd=ROOT, check=True)
    current = assets.inventory()
    locked = json.loads(assets.LOCK.read_text("utf-8"))
    assets.compare(current, locked)
    assets.compare(locked, current)
    print(f"Verified {len(current)} source and extracted assets against the asset lock")
    # Reuse the freshly computed digests for the large models.
    hashes = {"app/src/main/assets/" + key: digest for key, digest in current.items()
              if not key.startswith("voice/sensevoice/")}
    require(not hashes.keys() - names, f"Locked assets outside source package: {sorted(hashes.keys() - names)}")
    for name in sorted(names - hashes.keys()):
        with (ROOT / name).open("rb") as stream:
            hashes[name] = assets.digest(stream)
    check_lfs_head(lfs, hashes, require_committed)
    if against is not None:
        readme = snapshot.archive_readme(version) if expected is None else None
        check_export_manifest(hashes, against, readme)
    if expected is not None:
        assets.compare(hashes, expected)
        print(f"Verified SHA256SUMS.source for all {len(hashes)} files")
    else:
        print(f"Local worktree only: {len(hashes)} source files hashed, SHA256SUMS.source absent")
    print("No unresolved LFS pointers or private signing files in the source set.")
    print("This offline check does not verify remote LFS availability, an independent checkout or an APK build.")


def verify_legacy():
    REQUIRED=[
        ASSETS/'usr/share/fcitx5/pinyin/dictionaries/modern-cn.dict',
        ASSETS/'usr/share/libime/zh_CN.lm',
        ASSETS/'voice/model-cn.zip',
        ASSETS/'voice/model-en.zip',
        ASSETS/'handwriting/rec.onnx',
        ROOT/'app/libs/onnxruntime-android-classes.jar',
        ROOT/'gradle/wrapper/gradle-wrapper.jar',
        ROOT/'app/src/main/assets/voice/vocabulary-v054.json',
    ]
    for p in REQUIRED:
        assert p.is_file() and p.stat().st_size > 0, f'Missing runtime asset {p}'
    libs=list((ROOT/'app/src/main/jniLibs/arm64-v8a').glob('*.so'))
    assert len(libs)>=20, f'Incomplete native ARM64 library set: {len(libs)}'
    versions=(ROOT/'build-logic/convention/src/main/kotlin/Versions.kt').read_text()
    assert re.search(r'baseVersionCode\s*=\s*43\b',versions),'Expected ARM64 code 432 base version 43'
    assert re.search(r'baseVersionName\s*=\s*"0.5.8"',versions),'Wrong version name'
    app=(ROOT/'app/build.gradle.kts').read_text()
    assert 'applicationId = "org.fcitx.fcitx5.android"' in app
    assert 'abiFilters += "arm64-v8a"' in app
    for p in ROOT.rglob('*'):
        relative_parts = p.relative_to(ROOT).parts
        generated = relative_parts[0] == 'build' or (relative_parts[0] in {'app', 'lib', 'codegen', 'build-logic'} and 'build' in relative_parts)
        if '.git' in p.parts or '.gradle' in p.parts or generated or p.is_dir():
            continue
        if p.suffix.lower() in {'.p12','.pfx','.jks','.keystore'}:
            raise AssertionError(f'Private signing material must not ship in source: {p}')
        if p.stat().st_size > 100_000_000:
            raise AssertionError(f'Single file too large for GitHub: {p}')
    # Guard calculator, native libraries and ONNX handwriting model by baseline digest.
    manifest = json.loads((ROOT / 'tools/ci/v052-preserved-assets.json').read_text())
    assert len(manifest['files']) == 31
    for relative, expected in manifest['files'].items():
        candidate = ROOT / relative
        assert candidate.is_file() and hashlib.sha256(candidate.read_bytes()).hexdigest() == expected, \
            f'0.5.2 preserved component changed: {relative}'
    print('Precompiled Android runtime source check: 0.5.8/432, %d ARM64 native libraries; runtime assets present; no signing keys'%len(libs))
    print('0.5.2 preserved calculator/native/model SHA256 checks:',len(manifest['files']))


if __name__ == "__main__":
    sys.dont_write_bytecode = True
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--require-committed", action="store_true",
                        help="Also reject local-only or changed LFS inputs against HEAD")
    parser.add_argument("--against", type=Path, metavar="SHA256SUMS.source",
                        help="Reject missing, changed or extra inputs relative to an independent export")
    args = parser.parse_args()
    gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
    if re.search(r'^\s*applicationId\s*=\s*"seesea\.ime"\s*$', gradle, re.MULTILINE):
        versions = (ROOT / "build-logic/convention/src/main/kotlin/Versions.kt").read_text(encoding="utf-8")
        verify_seesea(gradle, versions, args.require_committed, args.against)
    else:
        require(args.against is None, "--against needs a Seesea source tree")
        require(__debug__, "Legacy source checks require Python assertions")
        verify_legacy()
