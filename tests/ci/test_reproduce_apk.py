# SPDX-License-Identifier: LGPL-2.1-or-later
"""Reproducibility checks on synthetic data, no Gradle, Android or network."""
from contextlib import redirect_stdout
import hashlib
import io
from pathlib import Path
import sys
import tempfile
import unittest
import warnings
from zipfile import ZipFile

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "tools"))
from ci.verify_source import check_export_manifest
from release.reproduce_apk import compare, gradle_args, payload
from release.source_snapshot import archive_readme


class ReproductionTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        output = redirect_stdout(io.StringIO())
        output.__enter__()
        self.addCleanup(output.__exit__, None, None, None)

    def test_offline_full_compile(self):
        args = gradle_args("1798538835917", env={})
        for item in ("--offline", "--no-build-cache", "--rerun-tasks", "-Pkotlin.incremental=false",
                     "-Pksp.incremental=false", "-PbuildCommitHash=N/A", "-PbuildTimestamp=1798538835917"):
            self.assertIn(item, args)
        self.assertEqual(args[-1], ":app:assembleRelease")
        self.assertFalse(any("\n" in arg or "\r" in arg for arg in args))

    def test_reject_environment_drift_or_bad_metadata(self):
        for key in ("BUILD_TIMESTAMP", "BUILD_COMMIT_HASH", "BUILD_ABI", "BUILD_VERSION_NAME"):
            with self.subTest(key=key), self.assertRaises(ValueError):
                gradle_args("1798538835917", env={key: "override"})
        with self.assertRaises(ValueError):
            gradle_args("1798538835", env={})
        with self.assertRaises(ValueError):
            gradle_args("1798538835917", "x\n:app:installRelease", {})

    def test_exact_snapshot_includes_synthetic_readme(self):
        readme = archive_readme("0.81")
        manifest = self.root / "inputs"
        manifest.write_text(hashlib.sha256(readme).hexdigest() + "  README.md\n" + "a" * 64 + "  input.kt\n")
        hashes = {"input.kt": "a" * 64}
        check_export_manifest(hashes, manifest, readme)
        self.assertNotIn("README.md", hashes)
        with self.assertRaisesRegex(ValueError, "1 missing, 1 added, 1 changed"):
            check_export_manifest({"new.kt": "a" * 64, "README.md": "b" * 64}, manifest, None)

    def write_apk(self, name, **extra):
        output = self.root / name
        with ZipFile(output, "w") as archive:
            for key, value in {"AndroidManifest.xml": b"app", "classes.dex": b"code", **extra}.items():
                archive.writestr(key, value)
        return output

    def test_v1_signatures_and_explicit_support_exception(self):
        apk = self.write_apk("a")
        other = self.write_apk("b", **{"META-INF/KEY.SF": b"certificate", "assets/support/file": b"local"})
        with self.assertRaisesRegex(ValueError, "1 changed"):
            compare(apk, other)
        compare(apk, other, exclude_support=True)

    def test_dex_and_profile_must_be_identical(self):
        apk = self.write_apk("a")
        for name in ("classes.dex", "classes2.dex", "assets/dexopt/baseline.prof", "META-INF/services/test"):
            with self.subTest(entry=name), self.assertRaisesRegex(ValueError, "1 changed"):
                compare(apk, self.write_apk("b", **{name: b"different"}), exclude_support=True)

    def test_reject_same_apk_and_duplicate_entries(self):
        apk = self.write_apk("a")
        with self.assertRaisesRegex(ValueError, "independent"):
            compare(apk, apk)
        with warnings.catch_warnings(), ZipFile(apk, "a") as archive:
            warnings.simplefilter("ignore", UserWarning)
            archive.writestr("classes.dex", b"second")
        with self.assertRaisesRegex(ValueError, "Duplicate"):
            payload(apk)

