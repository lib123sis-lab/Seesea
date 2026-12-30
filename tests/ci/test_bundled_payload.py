# SPDX-License-Identifier: LGPL-2.1-or-later
"""Exercise the APK asset checks without model downloads or an Android build."""
from io import BytesIO
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZIP_DEFLATED, ZIP_STORED, ZipFile

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "tools" / "ci"))
import check_bundled_payload as payload


MODELS = (
    "handwriting/youmo/char_image.ort",
    "handwriting/youmo/char_path.ort",
    "handwriting/rec.onnx",
)
SOURCE = b"synthetic model\x00\xff" * 16


class MappedModelTests(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.source = Path(folder.name) / "source"
        self.source.write_bytes(SOURCE)

    def check(self, name, data=SOURCE, method=ZIP_STORED):
        buf = BytesIO()
        with ZipFile(buf, "w", compression=method) as apk:
            if data is not None:
                apk.writestr("assets/" + name, data)
        with ZipFile(buf) as apk:
            payload.check_asset(apk, name, self.source)

    def test_stored_original(self):
        for name in MODELS:
            with self.subTest(model=name):
                self.check(name)

    def test_deflated_original_rejected(self):
        for name in MODELS:
            with self.subTest(model=name), self.assertRaisesRegex(ValueError, "ZIP_STORED"):
                self.check(name, method=ZIP_DEFLATED)

    def test_same_length_different_bytes_rejected(self):
        for name in MODELS:
            with self.subTest(model=name), self.assertRaisesRegex(ValueError, "does not match"):
                self.check(name, SOURCE[:-1] + b"\x01")

    def test_wrong_length_rejected_before_hashing(self):
        with patch.object(payload, "digest", side_effect=AssertionError("unexpected hashing")):
            for name in MODELS:
                with self.subTest(model=name), self.assertRaisesRegex(ValueError, "does not match"):
                    self.check(name, SOURCE[:-1])

    def test_missing_model_rejected(self):
        for name in MODELS:
            with self.subTest(model=name), self.assertRaises(KeyError):
                self.check(name, None)

    def test_other_assets_can_still_be_compressed(self):
        self.check("handwriting/youmo/manifest.txt", method=ZIP_DEFLATED)


if __name__ == "__main__":
    unittest.main()
