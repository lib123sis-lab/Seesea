"""Run with python tools/eval/test_replay.py."""
import unittest
from collections import Counter

import replay


class ReplayTest(unittest.TestCase):
    def test_fixtures(self):
        rows = list(replay.generate())
        self.assertEqual(rows, list(replay.generate()))
        self.assertEqual(len(rows), len({(r[1], r[3], r[4]) for r in rows}))
        self.assertGreaterEqual(len(rows), 87000)
        self.assertGreaterEqual(len({r[4] for r in rows}), 43500)
        for layout in ("26", "9"):
            counts = Counter(mode for _, keyboard, mode, *_ in rows if keyboard == layout)
            self.assertGreaterEqual(sum(counts.values()), 43500)
            self.assertGreaterEqual(sum(1 for r in rows if r[1] == layout and not r[5].startswith("optional-")), 43500)
            self.assertEqual(counts["mixed"] + counts["initial"], 10000)
            self.assertGreaterEqual(counts["interleaved"], 2500)
            self.assertGreaterEqual(counts["omission"] + counts["adjacent"], 4900)
            self.assertEqual(counts["transpose"] + counts["repeat"], 5000)
            self.assertEqual(counts["t9_neighbor"], 2500 if layout == "9" else 0)
            self.assertEqual(counts["english"], 5000)
            self.assertGreater(counts["bilingual"], 0)
        for _, layout, _, query, _, _ in rows:
            self.assertRegex(query, "^[2-9]+$" if layout == "9" else "^[a-z]+$")

    def test_sentences_are_separate_from_the_lexicon(self):
        cases = list(replay.scenario_sentences())
        self.assertEqual(len(cases), 10000)
        self.assertEqual(len({case[4] for case in cases}), 5000)
        for full, nine in zip(cases[::2], cases[1::2]):
            self.assertEqual(full[3].translate(replay.T9), nine[3])
            self.assertEqual(full[4], nine[4])
            self.assertEqual(full[5], "synthetic")

    def test_readings(self):
        terms = {w: p for w, p, _, n in replay.vocabulary() if n == "verified-vocabulary"}
        self.assertGreaterEqual(len(terms), 460)
        self.assertEqual(terms["命令行工具"], ["ming", "ling", "hang", "gong", "ju"])
        self.assertEqual(terms["乐清市"], ["yue", "qing", "shi"])

    def test_missing_is_not_a_miss(self):
        cases = [("a", "9", "initial", key, word, "test")
                 for key, word in [("97", "舟山"), ("97", "早上"), ("98", "下午"), ("96", "我们")]]
        obs = [dict(layout="9", code="97", candidates=["早上", "舟山"]),
               dict(layout="9", code="98", candidates=[])]
        result = replay.score(cases, obs)["9/initial"]
        self.assertEqual(result, dict(cases=4, observed=3, unobserved=1, top1=1,
                                      top3=2, top10=2, absent=1))
        self.assertEqual(replay.score(cases, obs, by_source=True)["9/initial/test"], result)
        with self.assertRaises(ValueError):
            replay.score(cases, obs + obs)


if __name__ == "__main__":
    unittest.main()
