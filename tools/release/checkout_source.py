#!/usr/bin/env python3
# SPDX-License-Identifier: LGPL-2.1-or-later
"""Recreate a pinned public source tree offline, with verified LFS bytes from its source ZIP.

No network, changes to Git references, cache reuse, build execution or signing operations.
Use a fresh destination outside the input repository. The result has no .git directory.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import re
import subprocess
import tempfile
import zipfile


def require(ok, message):
    if not ok:
        raise ValueError(message)


def tracked_path(name):
    p = PurePosixPath(name)
    require(name and str(p) == name and not p.is_absolute() and "\\" not in name and ":" not in name and
            all(part not in ("", ".", "..") and part.lower() != ".git" for part in p.parts),
            "Nonportable path in release tree")
    return name


def manifest(raw):
    result = {}
    for line in raw.decode("utf-8").splitlines():
        digest, name = line.split("  ", 1)
        require(name not in result and re.fullmatch(r"[0-9a-f]{64}", digest), "Malformed manifest")
        result[tracked_path(name)] = digest
    return result


def checkout(repo, revision, archive, destination):
    repo, archive, destination = (Path(p).absolute() for p in (repo, archive, destination))
    require(re.fullmatch(r"[a-f0-9]{40}|v[0-9.]+(?:-[0-9]+)?", revision), "Expected a release tag or full SHA")
    require(not destination.exists() and not destination.is_symlink() and
            not destination.resolve().is_relative_to(repo.resolve()), "Choose a fresh directory outside the repository")
    with tempfile.TemporaryDirectory(prefix="checkout-", dir=destination.parent) as work:
        scratch = Path(work).resolve()
        stage = scratch / "src"
        stage.mkdir()
        env = dict(os.environ, GIT_INDEX_FILE=str(scratch / "verify.index"),
                   GIT_NO_LAZY_FETCH="1", GIT_LFS_SKIP_SMUDGE="1", GIT_ALLOW_PROTOCOL="file")

        def git(*args):
            return subprocess.check_output(["git", "-c", "safe.directory=" + repo.resolve().as_posix(),
                "-c", "core.longpaths=true", "-c", "core.autocrlf=false", "-c", "filter.lfs.required=false",
                "-c", "filter.lfs.process=", "-c", "filter.lfs.smudge=", "-C", str(repo),
                "--work-tree=" + str(stage), *args], env=env)

        commit = git("rev-parse", "--verify", revision + "^{commit}").decode().strip()
        tree = {}
        for item in git("ls-tree", "-rz", commit).decode().rstrip("\0").split("\0"):
            meta, path = item.split("\t", 1)
            mode, kind, oid = meta.split()
            require(kind == "blob" and mode in ("100644", "100755"), "Special file: " + path)
            tree[tracked_path(path)] = oid
        require(len({n.casefold() for n in tree}) == len(tree), "Ambiguous archive path")
        git("read-tree", commit)
        git("checkout-index", "--all", "--prefix=" + stage.as_posix() + "/")
        sums = "SHA256SUMS.source"
        original = (stage / sums).read_bytes()
        ledger = manifest(original)
        extras = tree.keys() - ledger.keys() - {sums}
        require(ledger.keys() <= tree.keys() and all(n.startswith(("site/", ".github/")) for n in extras),
                "Unaccounted files in release tree")
        hydrated = 0
        with zipfile.ZipFile(archive) as source:
            names = source.namelist()
            roots = {n.split("/", 1)[0] for n in names}
            require(len(roots) == 1 and len(names) == len(ledger) + 1, "Unexpected ZIP layout")
            prefix = tracked_path(roots.pop()) + "/"
            require(set(names) == {prefix + n for n in [*ledger, sums]} and
                    source.getinfo(prefix + sums).file_size == len(original) and source.read(prefix + sums) == original,
                    "ZIP manifest differs from Git")
            for name, oid in tree.items():
                file = stage / name
                require(file.is_file() and not file.is_symlink() and stage in file.resolve().parents, name)
                size = file.stat().st_size
                git_hash = hashlib.sha1(f"blob {size}\0".encode())
                sha = hashlib.sha256()
                with file.open("rb") as f:
                    while chunk := f.read(1 << 20):
                        git_hash.update(chunk)
                        sha.update(chunk)
                require(git_hash.hexdigest() == oid, "Checkout differs from commit: " + name)
                if name not in ledger:
                    continue
                info = source.getinfo(prefix + name)
                pointer = (f"version https://git-lfs.github.com/spec/v1\noid sha256:{ledger[name]}\n"
                           f"size {info.file_size}\n").encode()
                hydrate = size == len(pointer) and file.read_bytes() == pointer
                if not hydrate:
                    require(sha.hexdigest() == ledger[name] and size == info.file_size, "Wrong source: " + name)
                content = hashlib.sha256()
                with source.open(info) as src:
                    if hydrate:
                        with file.open("wb") as output:
                            while chunk := src.read(1 << 20):
                                content.update(chunk)
                                output.write(chunk)
                        hydrated += 1
                    else:
                        while chunk := src.read(1 << 20):
                            content.update(chunk)
                require(content.hexdigest() == ledger[name], "Bad ZIP entry: " + name)
        require(stage.resolve().parent == scratch and not destination.exists(), "Checkout location changed")
        stage.rename(destination)
        return dict(commit=commit, git_files=len(tree), archive_files=len(ledger)+1, extra_files=len(extras),
                    materialized_lfs=hydrated, manifest_sha256=hashlib.sha256(original).hexdigest())


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("repo", type=Path)
    parser.add_argument("revision")
    parser.add_argument("archive", type=Path)
    parser.add_argument("destination", type=Path)
    print(json.dumps(checkout(**vars(parser.parse_args())), indent=2))
