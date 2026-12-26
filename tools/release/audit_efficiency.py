"""Measure one Seesea release archive and replay an optional local SSD1 update."""
import argparse
from collections import defaultdict
import hashlib
import json
from pathlib import Path
import sys
import tempfile
from zipfile import ZipFile

from update_plan import build, index
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "ci"))
from audit_descriptor import validate_descriptor


def entry_hash(archive, name):
    digest = hashlib.sha256()
    with archive.open(name) as stream:
        while block := stream.read(1 << 20):
            digest.update(block)
    return digest.hexdigest()


def audit(target, base=None):
    report = {"bytes": target.stat().st_size}
    with ZipFile(target) as apk:
        files = apk.namelist()
        if len(files) != len(set(files)):
            raise ValueError("Duplicate APK paths")
        desc = json.loads(apk.read("assets/descriptor.json"))
        report["descriptorFiles"] = validate_descriptor(desc)
        for name, digest in desc["files"].items():
            if digest and entry_hash(apk, "assets/" + name) != digest:
                raise ValueError(f"Incorrect native asset {name}")
        for name in ("assets/lexicon/abbreviation-conflicts.json", "assets/theme/ext/v2/nankanhai/handwriting_8f.webp"):
            if name in files:
                raise ValueError(f"Retired asset {name}")
        for name in ("lexicon/full.slx", "lexicon/readings.tsv", "theme/ext/v1/nankanhai/animations/thinking_8f.webp",
                     "lexicon/legacy-v042-defaults.txt", "lexicon/manifest-v043.json"):
            if apk.getinfo("assets/" + name).file_size == 0:
                raise ValueError(name)
        groups = defaultdict(list)
        for entry in apk.infolist():
            if entry.file_size:
                groups[entry.file_size, entry.CRC].append(entry)
        duplicates = []
        for group in groups.values():
            if len(group) < 2:
                continue
            hashes = defaultdict(list)
            for item in group:
                hashes[entry_hash(apk, item)].append(item)
            duplicates.extend(items for items in hashes.values() if len(items) > 1)
        report["duplicateGroups"] = len(duplicates)
        report["repeatedUncompressedBytes"] = sum(i.file_size for g in duplicates for i in g[1:])
        report["repeatedLargeFiles"] = [[i.filename for i in g] for g in duplicates if g[0].file_size >= 200000]
        for feature in ("voice", "translation"):
            report[feature + "CompressedBytes"] = sum(i.compress_size for i in apk.infolist()
                if i.filename.startswith(f"assets/{feature}/"))
        if base:
            def models(z):
                return {i.filename: entry_hash(z, i) for i in sorted(z.infolist(), key=lambda i: i.header_offset)
                        if i.filename.startswith(("assets/voice/", "assets/translation/")) and i.file_size > 1048576}
            with ZipFile(base) as old:
                before, after = models(old), models(apk)
                report["modelBytesIdentical"] = bool(before) and before == after
                report["modelOrderIdentical"] = list(before) == list(after)
    if base:
        report["baseBytes"] = base.stat().st_size
        with tempfile.TemporaryDirectory(prefix="seesea-replay-") as directory:
            build(target, [base], Path(directory), [])
            plan = json.loads(next(Path(directory).glob("*.json")).read_bytes())
            report["targetSha256"] = plan["target"]
            report["replayedDeltaBytes"] = [row["size"] for row in plan["deltas"]]
            report["fullBlockCount"] = len(plan["hashes"])
    else:
        report["targetSha256"] = index(target)["sha"]
    return report


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--base", type=Path)
    args = parser.parse_args()
    print(json.dumps(audit(args.apk, args.base), indent=2))
