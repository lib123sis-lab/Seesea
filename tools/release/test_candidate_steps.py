"""Offline tests only. No device, application data or real adb needed."""
import contextlib
import io
import json
from pathlib import Path
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch

import candidate_steps as cs


class StepsTest(unittest.TestCase):
    def test_known_trace_and_thresholds(self):
        code = "jinjinyouwei"
        top = [cs.CASES[code], "今年"]
        rows = [["今"]] * 6 + [top[::-1]] * 3 + [top] * 3
        trace = cs.score(code, rows)
        self.assertEqual([None] * 6 + [2] * 3 + [1] * 3, [s["limit"] for s in trace])
        self.assertEqual([None] * 6 + [2] * 3 + [1] * 3, [s["rank"] for s in trace])
        self.assertFalse(any(s["flags"] for s in trace))
        rows[10] = top[::-1]
        rows[11] = ["津津有味而"]
        trace = cs.score(code, rows)
        self.assertEqual(["REGRESSED", "MISS"], trace[10]["flags"])
        self.assertEqual(["DISAPPEARED", "MISS"], trace[11]["flags"])
        self.assertEqual("津津有味而", trace[-1]["first"])

    def test_unknown_is_not_absent_or_pass(self):
        trace = cs.score("jjyw", [["津津有味"], None, ["今"], []])
        self.assertEqual([[], ["UNKNOWN"], [], ["MISS"]], [s["flags"] for s in trace])
        with self.assertRaises(ValueError):
            cs.score("jjyw", [])

    def test_endpoints_and_mapping(self):
        for code, target in cs.CASES.items():
            self.assertTrue(set(code) <= cs.KEYS.keys())
            self.assertEqual(1, cs.limit(code, len(code)))
            self.assertEqual(["MISS"], cs.score(code, [["别的", target]] * len(code))[-1]["flags"])
        self.assertIn("".join("wo deng hui er gei ni da dian hua".split()), cs.CASES)

    def test_only_indexed_ime_cells_in_visual_order(self):
        raw = """<hierarchy>
            <node package="seesea.ime" bounds="[300,1400][530,1500]" content-desc="津津有味 2/9"/>
            <node package="seesea.ime" bounds="[0,1400][300,1500]" content-desc="今天 1/9"/>
            <node package="seesea.ime" bounds="[0,1500][300,1700]" content-desc="键盘 3/9"/>
            <node package="org.fcitx.v058fixture" bounds="[0,1400][300,1500]" content-desc="错误 1/9"/>
        </hierarchy>dumped"""
        self.assertEqual(["今天", "津津有味"], cs.parse_row(raw))
        for broken in ("", raw.replace("1/9", "3/9"), raw.replace("2/9", "2/3"), raw[:50]):
            self.assertIsNone(cs.parse_row(broken))

    def test_capture_replay_and_evidence_integrity(self):
        focus = ["org.fcitx.v058fixture/.M23Activity"]
        taps = []

        def fake(cmd, timeout):
            command = cmd[-1]
            if command.startswith("input tap"):
                taps.append(command)
                return b""
            if command == "-p":
                return b"\x89PNG\r\n\x1a\n12345678\0\0\x048\0\0\x09\x60" + bytes([len(taps)])
            return {
                "getprop ro.kernel.qemu": "1", "getprop ro.build.version.sdk": "35",
                "wm size": "Physical size: 1080x2400",
                "settings get secure default_input_method":
                    "seesea.ime/org.fcitx.fcitx5.android.input.FcitxInputMethodService",
                "am start -W -n org.fcitx.v058fixture/.M23Activity": "OK",
                "dumpsys window | grep mCurrentFocus": focus[0], "pidof seesea.ime": "42",
                "dumpsys input_method | grep mInputShown": "mInputShown=true",
                "dumpsys package seesea.ime | grep versionCode": "versionCode=1",
            }[command].encode()

        with tempfile.TemporaryDirectory() as tmp, contextlib.redirect_stdout(io.StringIO()), \
                patch.object(cs.subprocess, "check_output", fake), patch.object(cs.time, "sleep"):
            folder = Path(tmp) / "run"
            args = SimpleNamespace(out=folder, adb="mock", serial="emulator-5554",
                                   case=["jjyw"], delay=0.4, xml=False)
            self.assertEqual(2, cs.capture(args))
            self.assertEqual(["input tap 756 1824"] * 2 + ["input tap 594 1640", "input tap 162 1640"],
                             taps[-4:])
            path = folder / "review.json"
            manual = json.loads(path.read_text(encoding="utf-8"))
            for step in manual.values():
                step["row"] = ["今"]
            cs.write_json(path, manual)
            self.assertEqual(1, cs.replay(args))
            manual["jjyw-04.png"]["row"] = ["津津有味"]
            cs.write_json(path, manual)
            self.assertEqual(0, cs.replay(args))
            (folder / "jjyw-04.png").write_bytes(b"changed")
            with self.assertRaisesRegex(ValueError, "Screenshot mismatch"):
                cs.replay(args)
            focus[0] = "com.example/.Editor"
            taps.clear()
            args.out = Path(tmp) / "other"
            with self.assertRaisesRegex(RuntimeError, "lost focus"):
                cs.capture(args)
            self.assertFalse(taps)
            args.serial = "physical"
            with self.assertRaisesRegex(ValueError, "Emulators only"):
                cs.capture(args)


if __name__ == "__main__":
    unittest.main()
