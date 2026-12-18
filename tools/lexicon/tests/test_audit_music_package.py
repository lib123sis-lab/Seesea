"""Synthetic fixture tests for D07 pinned MusicBrainz asset audit."""
import hashlib
import json
import sys
import tempfile
import unittest
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from audit_music_package import audit


class MusicPackageAuditTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.music = self.root / "data/music/v054"
        self.asset = self.root / "app/src/main/assets/dictionaries"
        self.music.mkdir(parents=True)
        self.asset.mkdir(parents=True)
        self.raw = (
            "词语\t拼音\t类别\tMusicBrainz录音ID\n"
            "一万次悲伤\tyi'wan'ci'bei'shang\t音乐\t28f97acf-6d35-47dc-a904-f0e9e4a64a99\n"
            "北方\tbei'fang\t音乐\t97e8bef6-55ae-4643-8fca-a909625c86d4\n"
        ).encode()
        (self.music / "music-vocabulary.tsv").write_bytes(self.raw)
        (self.asset / "music-vocabulary.tsv").write_bytes(self.raw)
        self.manifest = {
            "recording_mbids": 10,
            "unique_music_spellings": 2,
            "files": {"music-vocabulary.tsv": {
                "bytes": len(self.raw), "sha256": hashlib.sha256(self.raw).hexdigest()
            }},
        }
        self.save_manifest()

    def save_manifest(self):
        (self.music / "manifest.json").write_text(json.dumps(self.manifest), encoding="utf-8")

    def test_good_source_and_asset_not_mistaken_for_apk_or_asr(self):
        result = audit(self.root)
        self.assertEqual(result["validated_unique_music_spellings"], 2)
        self.assertEqual(result["source_manifest_recording_mbids"], 10)
        self.assertFalse(result["apk_contents_verified"])
        self.assertFalse(result["voice_hotword_inference_verified"])

    def test_tampered_android_asset_rejected(self):
        (self.asset / "music-vocabulary.tsv").write_bytes(self.raw + b"modification")
        with self.assertRaisesRegex(ValueError, "Android asset"):
            audit(self.root)

    def test_stale_manifest_count_rejected(self):
        self.manifest["unique_music_spellings"] = 3
        self.save_manifest()
        with self.assertRaisesRegex(ValueError, "stale"):
            audit(self.root)

    def test_manifest_bytes_or_hash_rejected(self):
        self.manifest["files"]["music-vocabulary.tsv"]["bytes"] -= 1
        self.save_manifest()
        with self.assertRaisesRegex(ValueError, "pinned provenance"):
            audit(self.root)


if __name__ == "__main__":
    unittest.main()
