# SPDX-License-Identifier: LGPL-2.1-or-later
"""Source preflight tests with synthetic Git responses, no checkout mutations."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "tools"))
from ci import verify_source as source
from release import source_snapshot


class InventoryTests(unittest.TestCase):
    def test_release_ci_is_included(self):
        self.assertTrue("tests/ci/test_source_inventory.py".startswith(source_snapshot.DIRECTORIES))

    def test_strict_mode_reports_missing_and_changed_together(self):
        tree = b"100644 blob aa 2000\tstable\000100644 blob bb 2000\tchanged\000"
        with tempfile.TemporaryDirectory() as tmp, patch.object(source, "ROOT", Path(tmp)):
            (Path(tmp) / ".git").mkdir()
            output = StringIO()
            with redirect_stdout(output), patch.object(source, "git", side_effect=[tree, b"cc\naa\n"]) as git:
                with self.assertRaisesRegex(ValueError, "1 missing, 1 changed"):
                    source.check_lfs_head({"stable", "changed", "new"}, {}, True)
                git.assert_called_with("hash-object", "--no-filters", "--", "changed", "stable")
            self.assertIn("absent from HEAD: new", output.getvalue())
            self.assertIn("differs from HEAD: changed", output.getvalue())
            self.assertNotIn("differs from HEAD: stable", output.getvalue())

    def test_pointer_hashing_and_tiny_legacy_blob(self):
        digest = "a" * 64
        pointer = f"version https://git-lfs.github.com/spec/v1\noid sha256:{digest}\nsize 3\n".encode()
        tree = f"100644 blob aa {len(pointer)}\tmodel\000100644 blob bb 3\ttiny\000".encode()
        batch = f"aa blob {len(pointer)}\n".encode() + pointer + b"\nbb blob 3\nabc\n"
        with tempfile.TemporaryDirectory() as tmp, patch.object(source, "ROOT", Path(tmp)):
            (Path(tmp) / ".git").mkdir()
            (Path(tmp) / "model").write_bytes(b"123")
            with redirect_stdout(StringIO()), patch.object(source, "git", side_effect=[tree, batch, b"bb\n"]) as git:
                source.check_lfs_head({"tiny", "model"}, {"model": digest}, True)
                git.assert_called_with("hash-object", "--no-filters", "--", "tiny")
            with redirect_stdout(StringIO()), patch.object(source, "git", side_effect=[tree, batch]):
                with self.assertRaisesRegex(ValueError, "1 changed"):
                    source.check_lfs_head({"tiny", "model"}, {"model": "b" * 64})

    def test_history_free_archive_cannot_claim_git_coverage(self):
        with tempfile.TemporaryDirectory() as tmp, patch.object(source, "ROOT", Path(tmp)):
            with self.assertRaisesRegex(ValueError, "needs a Git checkout"):
                source.check_lfs_head(set(), {}, True)
