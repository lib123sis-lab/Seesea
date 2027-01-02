# SPDX-License-Identifier: LGPL-2.1-or-later
import json
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "tools" / "ci"))
from check_candidate_replay import measure, parse


def log(rows):
    return ("INSTRUMENTATION_RESULT: samples=" + json.dumps(rows) +
            "\nINSTRUMENTATION_CODE: -1\n")


class ReplayTests(unittest.TestCase):
    row = ["huyishi", [850, "huyish", ["湖一师"]], [950, "hu yi shi", ["湖一师"]]]

    def test_intermediate_empty_and_lost_leader(self):
        frames = [[10, "wo qu", []], [20, "woqu", ["我去"]], [30, "woqu", ["我", "我去"]],
                  [40, "woqu", ["我去"]]]
        source = log([["woqu", frames]])
        rows = list(measure(parse(source, ["woqu"], every=True), {"woqu": "我去"}))
        self.assertEqual(["empty", "first", "lower", "first"], [r[6] for r in rows])
        for invalid in [source + "INSTRUMENTATION_RESULT: error=timeout",
                        log([["woqu", frames[:1]]]), log([["woqu", frames[::-1]]])]:
            with self.assertRaises(ValueError):
                parse(invalid, every=True)

    def test_stale_target_does_not_score(self):
        first, last = measure(parse(log([self.row])), {"huyishi": "湖一师"})
        self.assertEqual((0, "preedit"), first[5:7])
        self.assertEqual((1, "first"), last[5:7])

    def test_accessibility_metadata_never_counts_as_a_candidate(self):
        for label in ("拼写建议 置信度100%", "拼寫建議 信心度80%",
                      "Spelling suggestion 置信度100%", "Spelling suggestion Confidence 93%"):
            item = [120, "nsni", ["你说你", label + " 那你"]]
            row, _ = measure([["nsni", item, item]], {"nsni": "那你"})
            self.assertEqual((2, "lower"), row[5:7])
            self.assertIn(label, row[7])
        item = [120, "nsni", ["Spelling suggestion 那你", "置信度100% 那你"]]
        row, _ = measure([["nsni", item, item]], {"nsni": "那你"})
        self.assertEqual("missing", row[6])

    def test_repeated_inputs_must_not_be_deduplicated(self):
        expected = ["huyishi"] * 2
        self.assertEqual(2, len(parse(log([self.row] * 2), expected)))
        with self.assertRaises(ValueError):
            parse(log([self.row]), expected)

    def test_missing_or_conflicting_exit_status(self):
        source = log([self.row])
        for broken in [source.replace("-1", "-10"), source + "INSTRUMENTATION_CODE: 0",
                       source + source, log([])]:
            with self.assertRaises(ValueError):
                parse(broken)

    def test_reversed_samples_and_invalid_rows(self):
        for late in [[1, "hu", []], [860, "", "word"], [900, "hu", [None]]]:
            with self.assertRaises(ValueError):
                parse(log([[*self.row[:2], late]]))

    def test_placeholder_is_distinct_from_no_display_and_no_target(self):
        for labels, status in [(["woqu"], "placeholder"), ([" "], "empty"), (["我取"], "missing")]:
            item = [100, "wo qu", labels]
            actual = list(measure([["woqu", item, item]], {"woqu": "我去"}))
            self.assertEqual(status, actual[1][6])


if __name__ == "__main__":
    unittest.main()
