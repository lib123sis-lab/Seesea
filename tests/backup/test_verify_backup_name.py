"""Exercise the naming CLI on synthetic backup ZIPs only."""
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from zipfile import ZipFile


TOOL = Path(__file__).resolve().parents[2] / "tools/backup/verify_backup_name.py"
NAME = "Seesea-user-data.zip"


class BackupNameTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.folder = Path(temp.name)

    def archive(self, name=NAME, package="seesea.ime"):
        path = self.folder / name
        path.parent.mkdir(parents=True, exist_ok=True)
        manifest = dict(schemaVersion=1, modules=[], entries=[],
                        metadata=dict(applicationId=package, versionName="0.81",
                                      versionCode=1762, exportedAt=1798727025000))
        with ZipFile(path, "w") as z:
            z.writestr("manifest.json", json.dumps(manifest))
            z.writestr("entries/preferences/values.json", "synthetic-private-content")
        return path

    def cli(self, path, *args, status=0):
        result = subprocess.run([sys.executable, "-B", "-X", "utf8", str(TOOL),
                                 "--file", str(path), *args], capture_output=True,
                                encoding="utf-8", timeout=15)
        output = result.stdout + result.stderr
        self.assertEqual(result.returncode, status, output)
        for sensitive in (str(self.folder), "synthetic-private-content", "SyntheticPhone"):
            self.assertNotIn(sensitive, output)
        return result.stdout

    def test_fixed_name_is_accepted_without_a_device_or_date(self):
        path = self.archive()
        info = json.loads(self.cli(path, "--check", "--json"))
        self.assertTrue(info["matches"])
        self.assertEqual(info["appStyle"], NAME)
        self.assertEqual(info["portable"], NAME)
        before = path.read_bytes()
        self.cli(path, "--apply")
        self.assertEqual(path.read_bytes(), before)

    def test_old_full_backups_pass_manifest_check_but_need_a_new_name(self):
        for name, package in (
            ("fcitx5-user-data_SyntheticPhone_v0.81_20261231T142345Z.zip", "org.fcitx.fcitx5.android"),
            ("fcitx5-auto-20261231-142345.zip", "org.fcitx.fcitx5.android.debug"),
            ("Seesea-user-data (1).zip", "seesea.ime.debug"),
        ):
            with self.subTest(name=name):
                path = self.archive(name, package)
                before = path.read_bytes()
                self.cli(path, "--check", status=1)
                self.assertIn(NAME, self.cli(path, "--device", "SyntheticPhone"))
                self.assertEqual(path.read_bytes(), before)
                self.cli(path, "--apply")
                self.assertFalse(path.exists())
                renamed = self.folder / NAME
                self.assertEqual(renamed.read_bytes(), before)
                self.cli(renamed, "--check")
                renamed.unlink()

    def test_never_presents_a_legacy_delta_as_an_independent_backup(self):
        delta = self.archive("fcitx5-auto-20270101-142345-d1-20261231-142345.zip")
        with ZipFile(delta, "a") as z:
            z.writestr("delta.json", json.dumps(dict(name="fcitx5-auto-20261231-142345.zip",
                                                    sha256="a" * 64, length=123)))
        before = delta.read_bytes()
        self.cli(delta, "--apply", status=2)
        self.assertEqual(delta.read_bytes(), before)
        self.assertFalse((self.folder / NAME).exists())

    def test_apply_refuses_to_replace_an_existing_file(self):
        source = self.archive("backup.zip")
        original = source.read_bytes()
        target = self.folder / NAME
        target.write_bytes(b"keep this file")
        self.cli(source, "--apply", status=1)
        self.assertEqual(source.read_bytes(), original)
        self.assertEqual(target.read_bytes(), b"keep this file")

    def test_rejects_foreign_and_malformed_archives_without_renaming(self):
        foreign = self.archive("foreign.zip", "unrelated.app")
        broken = self.folder / "broken.zip"
        broken.write_bytes(b"not a ZIP")
        for path in (foreign, broken):
            before = path.read_bytes()
            self.cli(path, "--apply", status=2)
            self.assertEqual(path.read_bytes(), before)
            self.assertFalse((self.folder / NAME).exists())


if __name__ == "__main__":
    unittest.main()
