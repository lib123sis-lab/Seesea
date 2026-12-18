#!/usr/bin/env python3
"""Offline checks for the signing helper; NEVER signs or loads a private key."""
import hashlib
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
import sys

import sign_apk


class SignApkHelperTests(unittest.TestCase):
    def test_windows_build_tool_suffixes(self):
        base = Path("sdk") / "build-tools" / "35.0.1"
        with patch.object(sign_apk.os, "name", "nt"):
            self.assertEqual(sign_apk.tool_path(base, "zipalign").name, "zipalign.exe")
            self.assertEqual(sign_apk.tool_path(base, "apksigner").name, "apksigner.bat")

    def test_linux_build_tool_suffixes(self):
        base = Path("sdk") / "build-tools" / "35.0.1"
        with patch.object(sign_apk.os, "name", "posix"):
            self.assertEqual(sign_apk.tool_path(base, "zipalign").name, "zipalign")
            self.assertEqual(sign_apk.tool_path(base, "apksigner").name, "apksigner")

    def test_partial_copy_failure_does_not_leave_an_apk(self):
        # Synthetic, tiny inputs; no real keystore, Android tools or network.
        with tempfile.TemporaryDirectory(prefix="penguin-sign-fault-") as folder:
            root = Path(folder)
            tools = root / "sdk"
            tools.mkdir()
            for name in ("zipalign", "apksigner"):
                sign_apk.tool_path(tools, name).write_bytes(b"synthetic-executable")
            source = root / "debug.apk"
            source.write_bytes(b"synthetic-debug")
            keystore = root / "synthetic.p12"
            keystore.write_bytes(b"not-a-key")
            password = root / "password.txt"
            password.write_text("not-a-real-password")
            destination = root / "output.apk"

            def fake_run(command, **kwargs):
                if "--out" in command:
                    Path(command[command.index("--out") + 1]).write_bytes(b"synthetic-signed")
                return None

            def fail_during_copy(incoming, outgoing, length):
                outgoing.write(b"partial-apk")
                raise OSError("simulated disk-full while copying")

            argv = [
                "sign_apk.py", str(source), str(destination),
                "--build-tools", str(tools), "--keystore", str(keystore),
                "--password-file", str(password), "--alias", "preview"
            ]
            with patch.object(sys, "argv", argv), \
                 patch.object(sign_apk.subprocess, "run", side_effect=fake_run), \
                 patch.object(sign_apk.shutil, "copyfileobj", side_effect=fail_during_copy):
                with self.assertRaisesRegex(OSError, "simulated disk-full"):
                    sign_apk.main()
            self.assertFalse(destination.exists(), "Unverified partial APK must be cleaned up")

    def test_wrong_preview_certificate_cleans_unverified_output(self):
        with tempfile.TemporaryDirectory(prefix="penguin-cert-fault-") as folder:
            root = Path(folder)
            tools = root / "sdk"
            tools.mkdir()
            for name in ("zipalign", "apksigner"):
                sign_apk.tool_path(tools, name).write_bytes(b"test-tool")
            for name in ("debug.apk", "private.p12", "password.txt"):
                (root / name).write_bytes(b"synthetic")
            output = root / "new.apk"
            argv = ["sign_apk.py", str(root / "debug.apk"), str(output),
                    "--build-tools", str(tools), "--keystore", str(root / "private.p12"),
                    "--password-file", str(root / "password.txt"), "--alias", "test",
                    "--expected-cert-sha256", "1" * 64]

            def fake_run(command, **kwargs):
                if "--out" in command:
                    Path(command[command.index("--out") + 1]).write_bytes(b"synthetic-signed")
                return None

            response = ("Verified using v2 scheme (APK Signature Scheme v2): true\n"
                        "Signer #1 certificate SHA-256 digest: " + "0" * 64)
            with patch.object(sys, "argv", argv), \
                 patch.object(sign_apk.subprocess, "run", side_effect=fake_run), \
                 patch.object(sign_apk.subprocess, "check_output", return_value=response):
                with self.assertRaisesRegex(RuntimeError, "differs from the expected preview"):
                    sign_apk.main()
            self.assertFalse(output.exists(), "Mismatched certificate must not leave release-shaped APK")

    def test_verified_certificate_publishes_once_and_refuses_overwrite(self):
        with tempfile.TemporaryDirectory(prefix="penguin-sign-once-") as folder:
            root = Path(folder)
            tools = root / "sdk"
            tools.mkdir()
            for name in ("zipalign", "apksigner"):
                sign_apk.tool_path(tools, name).write_bytes(b"test-tool")
            for name in ("debug.apk", "private.p12", "password.txt"):
                (root / name).write_bytes(b"synthetic")
            output = root / "preview.apk"
            argv = ["sign_apk.py", str(root / "debug.apk"), str(output),
                    "--build-tools", str(tools), "--keystore", str(root / "private.p12"),
                    "--password-file", str(root / "password.txt"), "--alias", "test",
                    "--expected-cert-sha256", "a" * 64]
            def fake_run(command, **kwargs):
                if "--out" in command:
                    Path(command[command.index("--out") + 1]).write_bytes(b"verified-placeholder")
                return None
            response = ("Verified using v2 scheme (APK Signature Scheme v2): true\n"
                        "Signer #1 certificate SHA-256 digest: " + "a" * 64)
            with patch.object(sys, "argv", argv), \
                 patch.object(sign_apk.subprocess, "run", side_effect=fake_run), \
                 patch.object(sign_apk.subprocess, "check_output", return_value=response):
                sign_apk.main()
                self.assertEqual(output.read_bytes(), b"verified-placeholder")
                with self.assertRaises(SystemExit):
                    sign_apk.main()
                self.assertEqual(output.read_bytes(), b"verified-placeholder", "Existing APK must not be overwritten")

    def test_signing_tool_error_never_emits_target(self):
        with tempfile.TemporaryDirectory(prefix="penguin-sign-failed-") as folder:
            root = Path(folder)
            tools = root / "sdk"
            tools.mkdir()
            for name in ("zipalign", "apksigner"):
                sign_apk.tool_path(tools, name).write_bytes(b"test-tool")
            for name in ("debug.apk", "private.p12", "password.txt"):
                (root / name).write_bytes(b"synthetic")
            output = root / "unbuilt.apk"
            argv = ["sign_apk.py", str(root / "debug.apk"), str(output),
                    "--build-tools", str(tools), "--keystore", str(root / "private.p12"),
                    "--password-file", str(root / "password.txt"), "--alias", "test"]
            def fail_on_sign(command, **kwargs):
                if "--out" in command:
                    raise sign_apk.subprocess.CalledProcessError(1, command)
                return None
            with patch.object(sys, "argv", argv), \
                 patch.object(sign_apk.subprocess, "run", side_effect=fail_on_sign):
                with self.assertRaises(sign_apk.subprocess.CalledProcessError):
                    sign_apk.main()
            self.assertFalse(output.exists())

    def test_streamed_apk_sha256(self):
        with tempfile.TemporaryDirectory(prefix="penguin-sign-unit-") as folder:
            path = Path(folder) / "tiny.apk"
            data = b"synthetic test only; not a deployable Android APK"
            path.write_bytes(data)
            self.assertEqual(sign_apk.file_hash(path), hashlib.sha256(data).hexdigest())


if __name__ == "__main__":
    unittest.main()
