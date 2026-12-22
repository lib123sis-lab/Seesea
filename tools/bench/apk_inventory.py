"""Report duplicated payloads and unchanged model bytes in a Seesea release pair."""
import argparse
from collections import defaultdict
from hashlib import sha256
from zipfile import ZipFile

def digest(z, entry):
    h = sha256()
    with z.open(entry) as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            h.update(block)
    return h.digest()

def audit(apk, previous):
    seen = defaultdict(list)
    unchanged = 0
    with ZipFile(apk) as z, ZipFile(previous) as old:
        old_names = set(old.namelist())
        if len(z.namelist()) != len(set(z.namelist())):
            raise ValueError("duplicate ZIP entry")
        for info in sorted(z.infolist(), key=lambda x: -x.file_size):
            name = info.filename
            if not name.startswith(("assets/", "lib/")) or info.file_size < 4096:
                continue
            key = digest(z, info)
            seen[key].append(info)
            if info.file_size > 8 * 1024**2:
                same = name in old_names and digest(old, name) == key
                print(name, info.file_size, info.compress_size, "same" if same else "changed")
                if same:
                    unchanged += info.compress_size
        extra = 0
        for group in seen.values():
            if len(group) > 1:
                extra += sum(i.compress_size for i in group[1:])
                print("identical",group[0].file_size,*(i.filename for i in group))
        print("unchanged-large-entry-bytes", unchanged)
        print("duplicate-compressed-bytes", extra)

if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("apk")
    parser.add_argument("previous")
    args = parser.parse_args()
    audit(args.apk, args.previous)
