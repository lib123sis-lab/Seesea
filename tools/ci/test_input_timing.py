# SPDX-License-Identifier: LGPL-2.1-or-later
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from check_input_timing import summarize, summarize_chords


class TimingTest(unittest.TestCase):
    def test_complete_aligned_and_missing_or_incorrect(self):
        with TemporaryDirectory() as temp:
            path = Path(temp) / "run.txt"
            modes = ("plain", "tail", "middle")
            run = dict(commits=[[m, "woqu", "我去", True] for m in modes],
                       traversal=[dict(mode=m, case="woqu", editorMs=d) for m, d in zip(modes, [12, 15, 510])],
                       samples=[[m, "woqu", 22, "", "text=[我去] composing=[]"] for m in modes])

            def check(code=-1):
                path.write_text("".join(f"INSTRUMENTATION_RESULT: {k}={json.dumps(v)}\n"
                                        for k, v in run.items()) + f"INSTRUMENTATION_CODE: {code}\n", "utf8")
                return summarize([path], 3)

            report = check()
            self.assertTrue(report["complete"])
            self.assertEqual([15, 510, 1], [report[k] for k in ("median", "p95", "over500")])
            self.assertFalse(summarize([path])["complete"])
            self.assertFalse(check(0)["complete"])
            with self.assertRaises(ValueError):
                summarize([path, path])
            run["commits"][1][3] = False
            self.assertFalse(check()["complete"])
            run["commits"][1][3] = True
            run["traversal"][1]["editorMs"] = -1
            self.assertFalse(check()["complete"])
            run["traversal"].pop()
            self.assertFalse(check()["complete"])

    def test_chords_reject_false_matches_missing_samples_and_replays(self):
        with TemporaryDirectory() as temp:
            path = Path(temp) / "overlap.txt"
            seed = "zigzszeizhezhuwoqunihaogzszi"
            rows = []
            for i in range(30):
                cut = i % 5 * 2
                gap = ([167, 100] + [67] * 8)[i % 10]
                rows.append([i, len(seed), gap, i % 3 != 2, len(seed)*gap, 70, True, seed[cut:] + seed[:cut]])

            def report():
                path.write_text("INSTRUMENTATION_RESULT: samples=" + json.dumps(rows)
                                + "\nINSTRUMENTATION_CODE: -1\n", "utf8")
                return summarize_chords([path], minimum=840)

            self.assertTrue(report()["observed_within_target"])
            self.assertFalse(summarize_chords([path])["complete"])
            self.assertFalse(summarize_chords([path, path], minimum=840)["complete"])
            rows[0][5] = 245
            self.assertTrue(report()["complete"])
            self.assertFalse(report()["observed_within_target"])
            rows[0][-1] = "iz" + seed[2:]
            self.assertFalse(report()["complete"])
            rows.pop()
            self.assertFalse(report()["complete"])

