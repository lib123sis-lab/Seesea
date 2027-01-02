# SPDX-License-Identifier: LGPL-2.1-or-later
"""Host-side DocumentsUI tests. No emulator or ADB connection is needed."""
import hashlib
from io import BytesIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import Mock, patch
from xml.etree.ElementTree import Element
from zipfile import ZipFile

import backup_roundtrip as backup


ZIP = "Seesea-user-data.zip"
OLD = "fcitx5-auto-20261231-142345.zip"
PICKER = "com.google.android.documentsui"


class PickerTests(unittest.TestCase):
    def setUp(self):
        self.device = object.__new__(backup.Device)
        self.device.page = Mock()
        self.device.choose = Mock()
        self.device.tap = Mock()
        self.device.collect = Mock()
        self.device.digest = Mock(return_value=None)
        self.device.nodes = []

    def test_default_title_must_be_in_the_edit_field(self):
        for title in (ZIP, OLD, "Seesea-user-data (1).zip"):
            device = self.device
            device.nodes = [
                Element("node", text="SAVE", package=PICKER, enabled="true"),
                Element("node", text=ZIP, package=PICKER),
                Element("node", text=title, package=PICKER, **{"class": "android.widget.EditText"}),
            ]
            if title == ZIP:
                device.export("defaults")
                device.collect.assert_called_with("defaults", None)
            else:
                with self.assertRaisesRegex(RuntimeError, "default"):
                    device.export("defaults")

    def test_existing_target_is_updated_without_the_picker(self):
        device = self.device
        device.digest.return_value = "a" * 64
        device.export("defaults")
        device.tap.assert_not_called()
        device.collect.assert_called_once_with("defaults", "a" * 64)
        device.nodes = [Element("node", text="SAVE", package=PICKER, enabled="true")]
        with self.assertRaisesRegex(RuntimeError, "picker"):
            device.export("defaults")

    def test_restore_current_or_legacy_file(self):
        for name in (ZIP, OLD, "fcitx5-user-data_device_v0.81_date.zip"):
            device = self.device
            device.names = Mock(return_value={name, ZIP, OLD})
            device.nodes = [Element("node", text=n, package=PICKER) for n in device.names()]
            device.choose = Mock(side_effect=[None, StopIteration])
            with self.assertRaises(StopIteration):
                device.restore(name, "restore")
            device.choose.assert_called_with(name, 1.8)


class CollectionTests(unittest.TestCase):
    def setUp(self):
        self.device = object.__new__(backup.Device)
        self.device.snapshots = Path("synthetic")
        self.device.appearance = {}
        self.device.digests = {}
        self.device.names = Mock(return_value={ZIP, OLD})
        data = BytesIO()
        with ZipFile(data, "w") as archive:
            for item in ("usage", "selections", "skips"):
                archive.writestr(f"entries/user-ranking/{item}.tsv", "")
            archive.writestr("entries/preferences/values.json", '{"entries":[]}')
            archive.writestr("entries/appearance/appearance.json", '{}')
        self.sample = data.getvalue()

    def test_existing_file_stops_before_app_reset(self):
        self.device.digest = Mock(return_value="a" * 64)
        self.device.shell = Mock()
        with self.assertRaisesRegex(RuntimeError, "Existing Seesea-user-data"):
            self.device.fresh()
        self.device.shell.assert_not_called()

    def collect(self, *versions):
        previous = "a" * 64
        hashes = [hashlib.sha256(v).hexdigest() for v in versions]
        self.device.digest = Mock(side_effect=[previous, *(h for h in hashes for _ in range(2))])
        self.device.run = Mock()
        pulled = iter(versions)
        with (
            patch("backup_roundtrip.time.sleep"),
            patch("builtins.print"),
            patch.object(Path, "open", side_effect=[BytesIO(v) for v in versions]),
            patch.object(backup, "ZipFile", side_effect=lambda path: ZipFile(BytesIO(next(pulled)))),
        ):
            return self.device.collect("scheduled", previous)

    def test_waits_for_a_changed_complete_zip(self):
        self.assertEqual(self.collect(self.sample[:8], self.sample), (ZIP, {}))
        self.assertEqual(self.device.digests["scheduled"], hashlib.sha256(self.sample).hexdigest())
        self.assertEqual(self.device.run.call_count, 2)
        self.device.run.assert_called_with("pull", "/sdcard/Download/Seesea/" + ZIP,
                                           Path("synthetic/scheduled.zip"))

    def test_duplicate_is_rejected(self):
        self.device.names.return_value.add("Seesea-user-data (1).zip")
        with self.assertRaisesRegex(RuntimeError, "duplicated"):
            self.collect(self.sample)
        self.assertFalse(self.device.digests)


class SnapshotTests(unittest.TestCase):
    def setUp(self):
        self.device = object.__new__(backup.Device)
        self.device.snapshots = Path("synthetic")
        self.device.adb = ["test-only"]
        self.device.digests = {"custom": "a" * 64, "changed": "b" * 64}
        self.device.digest = Mock(side_effect=["b" * 64, "b" * 64, "a" * 64])
        self.temp = "/data/local/tmp/seesea-roundtrip.a4C3s1xD"
        self.device.shell = Mock(side_effect=["123", self.temp, "a" * 64, "", "", "123"])
        self.device.run = Mock()

    @patch("backup_roundtrip.file_digest", return_value="a" * 64)
    def test_verified_snapshot_reuses_existing_file(self, digest):
        self.device.reinstate("custom", "changed")
        self.assertEqual(self.device.digest.call_count, 3)
        self.device.run.assert_called_once_with("push", self.device.snapshots / "custom.zip", self.temp)
        self.device.shell.assert_any_call(f"cat {self.temp} > /sdcard/Download/Seesea/" + ZIP)
        self.device.shell.assert_any_call(f"rm -f {self.temp}")

    @patch("backup_roundtrip.file_digest", return_value="a" * 64)
    def test_rejects_a_truncated_binary_before_overwriting(self, digest):
        self.device.shell.side_effect = ["123", self.temp, "d" * 64, ""]
        with self.assertRaisesRegex(RuntimeError, "Bad upload"):
            self.device.reinstate("custom", "changed")
        self.device.shell.assert_called_with(f"rm -f {self.temp}")
        self.assertFalse(any(a.args[0].startswith("cat ") for a in self.device.shell.call_args_list))

    @patch("backup_roundtrip.file_digest", return_value="a" * 64)
    def test_unrecognized_destination_is_left_alone(self, digest):
        self.device.digest = Mock(return_value="c" * 64)
        with self.assertRaises(RuntimeError):
            self.device.reinstate("custom", "changed")
        self.device.run.assert_not_called()


class TeardownTests(unittest.TestCase):
    def test_host_cleanup_removes_only_staged_archives_even_if_adb_fails(self):
        with TemporaryDirectory() as folder:
            d = object.__new__(backup.Device)
            d.out = Path(folder)
            d._scratch = TemporaryDirectory(dir=folder)
            temp = Path(d._scratch.name)
            (temp / "custom.zip").write_bytes(b"QA")
            report = d.out / "result.json"
            report.write_bytes(b"{}")
            d.digests = {}
            d.shell = Mock(side_effect=RuntimeError("offline"))
            with self.assertRaises(RuntimeError):
                d.cleanup()
            self.assertFalse(temp.exists())
            self.assertTrue(report.exists())

    def test_clean_only_current_run_after_verified_snapshot(self):
        d = object.__new__(backup.Device)
        d._scratch = Mock()
        d.digests = {"scheduled": "a" * 64, "custom": "b" * 64}
        d.digest = Mock(return_value="b" * 64)
        d.shell = Mock()
        d.cleanup()
        d.shell.assert_any_call("rm -f " + backup.TARGET)
        d.shell.assert_any_call("rm -f /data/local/tmp/seesea-prefs.xml")

    def test_untracked_or_replaced_document_is_not_deleted(self):
        for current in (None, "c" * 64):
            d = object.__new__(backup.Device)
            d._scratch = Mock()
            d.digests = {"scheduled": "a" * 64}
            d.digest = Mock(return_value=current)
            d.shell = Mock()
            d.cleanup()
            d.shell.assert_called_once_with("rm -f /data/local/tmp/seesea-prefs.xml")


if __name__ == "__main__":
    unittest.main()
