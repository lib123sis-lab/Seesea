#!/usr/bin/env python3
"""Strict, read-only audit of the historical MusicBrainz vocabulary shipped in Android source assets.

This verifies source packaging inputs, not that an APK contains them, that libime
ranks words well, or that a voice recognizer uses them as acoustic hotwords.
"""
import csv
import hashlib
import io
import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
MUSIC = ROOT / "data/music/v054"
APP = ROOT / "app/src/main/assets/dictionaries"
UUID_RE = re.compile(r"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\Z")
SPELLING_RE = re.compile(r"[a-z]+(?:'[a-z]+)*\Z")


def audit(root=ROOT):
    music = root / "data/music/v054"
    source = music / "music-vocabulary.tsv"
    shipped_source = root / "app/src/main/assets/dictionaries/music-vocabulary.tsv"
    metadata = json.loads((music / "manifest.json").read_text(encoding="utf-8"))
    raw = source.read_bytes()
    entry = metadata["files"]["music-vocabulary.tsv"]
    if len(raw) != entry["bytes"] or hashlib.sha256(raw).hexdigest() != entry["sha256"]:
        raise ValueError("Music source differs from pinned provenance manifest")
    if shipped_source.read_bytes() != raw:
        raise ValueError("Android asset is not an exact copy of the reviewed music TSV")
    reader = csv.DictReader(io.StringIO(raw.decode("utf-8-sig")), delimiter="\t")
    if reader.fieldnames != ["词语", "拼音", "类别", "MusicBrainz录音ID"]:
        raise ValueError("Unexpected MusicBrainz dictionary columns")
    rows = list(reader)
    if len(rows) != metadata["unique_music_spellings"]:
        raise ValueError("The manifest's unique-music-spellings count is stale")
    seen = set()
    for row in rows:
        if None in row or not all(row.values()):
            raise ValueError("Empty or malformed music entry")
        if row["词语"] in seen or not SPELLING_RE.fullmatch(row["拼音"]) or not UUID_RE.fullmatch(row["MusicBrainz录音ID"]):
            raise ValueError("Duplicate title or malformed pronunciation/recording ID")
        seen.add(row["词语"])
    return {
        "source_manifest_recording_mbids": metadata["recording_mbids"],
        "validated_unique_music_spellings": len(seen),
        "distinct_referenced_recording_ids": len({r["MusicBrainz录音ID"] for r in rows}),
        "asset_matches_reviewed_source": True,
        "apk_contents_verified": False,
        "voice_hotword_inference_verified": False,
    }


if __name__ == "__main__":
    print(json.dumps(audit(), ensure_ascii=False, sort_keys=True))
