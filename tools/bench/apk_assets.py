# SPDX-License-Identifier: LGPL-2.1-or-later
"""Read-only APK audit. Stored files can require direct mappings; never repack here."""
import argparse
from collections import defaultdict
import json
from zipfile import ZipFile, ZIP_STORED
import zlib


def identical(apk, left, right):
    with apk.open(left) as a, apk.open(right) as b:
        while True:
            chunk = a.read(262144)
            if chunk != b.read(262144):
                return False
            if not chunk:
                return True


def deflated_size(apk, entry):
    compressor = zlib.compressobj(6, wbits=-15)
    with apk.open(entry) as stream:
        size = sum(len(compressor.compress(chunk))
                   for chunk in iter(lambda: stream.read(262144), b""))
    return size + len(compressor.flush())


def audit(path, minimum):
    buckets = defaultdict(list)
    stored = []
    duplicates = []
    with ZipFile(path) as apk:
        for entry in apk.infolist():
            if not entry.filename.startswith("assets/") or entry.file_size < minimum:
                continue
            buckets[entry.file_size, entry.CRC].append(entry)
            if entry.compress_type == ZIP_STORED:
                stored.append(dict(name=entry.filename, size=entry.file_size,
                                   deflate_saving=entry.file_size - deflated_size(apk, entry)))
        for bucket in buckets.values():
            entries = bucket.copy()
            while len(entries) > 1:
                first = entries.pop()
                copies = [other for other in entries if identical(apk, first, other)]
                if copies:
                    duplicates.append(dict(names=[e.filename for e in [first] + copies],
                                           size=first.file_size))
                    entries = [e for e in entries if e not in copies]
    return dict(minimum=minimum, assets=sum(map(len, buckets.values())), duplicates=duplicates,
        stored=sorted(stored, key=lambda row: -row["deflate_saving"]))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk")
    parser.add_argument("--minimum", type=int, default=1)
    args = parser.parse_args()
    print(json.dumps(audit(args.apk, args.minimum), indent=2))
