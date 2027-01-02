# SPDX-License-Identifier: LGPL-2.1-or-later
"""Guard against counting a good settled word as a good transition."""
import json
import unittest

from check_candidate_replay import measure, parse


class CandidateTransitions(unittest.TestCase):
    def replay(self, frames, sequence=None):
        cases = [["izdong", frames]]
        log = "INSTRUMENTATION_RESULT: samples=" + json.dumps(cases) + "\nINSTRUMENTATION_CODE: -1"
        return list(measure(parse(log, sequence, every=True), {"izdong": "自动"}))

    def test_transient_failures_remain_visible(self):
        frames = [
            [20, "izdon", ["自动"]],
            [40, "izdong", []],
            [70, "izdong", ["izdong"]],
            [78, "izdong", ["一"]],
            [85, "izdong", ["一", "自动"]],
            [92, "iz dong", ["拼写建议 置信度70% 自动"]],
        ]
        rows = self.replay(frames)
        self.assertEqual([r[6] for r in rows],
                         ["preedit", "empty", "placeholder", "missing", "lower", "first"])
        self.assertEqual([r[5] for r in rows], [0, 0, 0, 0, 2, 1])

    def test_missing_repeat_is_not_a_complete_run(self):
        with self.assertRaisesRegex(ValueError, "sequence"):
            self.replay([[1, "izdong", []], [2, "izdong", ["自动"]]], ["izdong", "izdong"])

    def test_only_settled_sample_is_incomplete(self):
        with self.assertRaisesRegex(ValueError, "two observations"):
            self.replay([[200, "izdong", ["自动"]]])

    def test_time_must_not_reverse(self):
        with self.assertRaisesRegex(ValueError, "reversed"):
            self.replay([[95, "izdong", ["自动"]], [30, "izdong", []]])


if __name__ == "__main__":
    unittest.main()
