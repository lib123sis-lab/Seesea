"""Restore LFS assets from the complete release source ZIP without modifying real files."""
from pathlib import Path
import argparse
import hashlib
import os
import re
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[2]
POINTER = re.compile(
    rb"version https://git-lfs.github.com/spec/v1\r?\noid sha256:([a-f0-9]{64})\r?\nsize ([0-9]+)\r?\n?"
)


def restore(archive, root):
    files = {}
    for line in (root / "SHA256SUMS.source").read_text(encoding="utf-8").splitlines():
        digest, name = line.split("  ", 1)
        files[name] = digest
    count = 0
    with zipfile.ZipFile(archive) as source:
        prefixes = [s.rsplit("/", 1)[0] for s in source.namelist() if s.endswith("/SHA256SUMS.source")]
        if len(prefixes) != 1:
            raise ValueError("Expected one complete source archive")
        for name, expected in files.items():
            path = root / name
            if not path.is_file() or path.stat().st_size > 180:
                continue
            if path.is_symlink() or root not in path.resolve().parents:
                raise ValueError(name)
            original = path.read_bytes()
            pointer = POINTER.fullmatch(original)
            if not pointer:
                continue
            if expected != pointer.group(1).decode("ascii"):
                raise ValueError("Pointer mismatch: " + name)
            info = source.getinfo(prefixes[0] + "/" + name)
            if info.file_size != int(pointer.group(2)):
                raise ValueError("Archive mismatch: " + name)
            sha = hashlib.sha256()
            temp = tempfile.NamedTemporaryFile(dir=path.parent, delete=False)
            try:
                with temp, source.open(info) as stream:
                    while block := stream.read(1024 * 1024):
                        sha.update(block)
                        temp.write(block)
                if sha.hexdigest() != expected or path.read_bytes() != original:
                    raise ValueError("Checksum or local file changed: " + name)
                os.replace(temp.name, path)
            finally:
                Path(temp.name).unlink(missing_ok=True)
            count += 1
    return count


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("archive", type=Path)
    args = parser.parse_args()
    print("Restored", restore(args.archive, ROOT), "LFS files")
