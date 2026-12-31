# SPDX-License-Identifier: LGPL-2.1-or-later
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import seesea_lexicon as lex


class LexiconTest(unittest.TestCase):
    def test_normal(self):
        self.assertEqual(("绿茶", "lv'cha"), lex.normal(" 绿茶", "LÜ ’ CHA"))
        self.assertEqual(("绿茶", "lv'cha"), lex.normal("绿茶", "lu: cha"))
        for text in ("", "lü2", "a|b"):
            with self.assertRaises(ValueError):
                lex.normal("词", text)

    def test_readings_and_provenance(self):
        with tempfile.TemporaryDirectory() as tmp:
            a, b = (Path(tmp) / name for name in ("a", "b"))
            a.write_text("长大\tzhang'da\t生活\n长大\tchang'da\t形容\n", encoding="utf8")
            b.write_text("长大\tzhang da\t成长\n", encoding="utf8")
            with patch.object(lex, "SOURCES", ("a", "b")), patch.object(lex, "source", lambda name: Path(tmp)/name):
                result, _, _ = lex.overlay()
                self.assertEqual(2, len(result))
                self.assertEqual((["a", "b"], ["生活", "成长"]), result["长大", "zhang'da"])
                b.write_text("长大\tzhang\n", encoding="utf8")
                with self.assertRaises(ValueError):
                    lex.overlay()

    def test_unknown_alias_fails(self):
        with patch.object(lex, "lines", return_value=["222=你好|ni'hao"]):
            with self.assertRaises(ValueError):
                list(lex.read_pairs())

    def test_common_pairs_with_competing_segmentations(self):
        curated, _, _ = lex.overlay()
        freq = lex.frequency()
        for word, reading in (("鲜花", "xian'hua"), ("鲜艳", "xian'yan"),
                              ("花园", "hua'yuan"), ("花粉", "hua'fen"), ("花瓶", "hua'ping")):
            key = (word, reading)
            self.assertTrue(key in curated, word)
            self.assertGreaterEqual(lex.rank(key, freq, curated), 100)

    def test_no_frequency_stacking(self):
        pair = ("今天", "jin'tian")
        freq = {"今天": 58}
        scores = [lex.rank(pair, freq, {pair: (names, [])}) for names in
                  (["daily-vocabulary"], ["daily-vocabulary", "verified-vocabulary"])]
        self.assertEqual(*scores)

    def test_review_tiers_and_modern_scores(self):
        pair = ("微信", "wei'xin")
        self.assertEqual("C", lex.grade(pair, {}, {}))
        self.assertEqual("U", lex.grade(pair, {}, {}, user=True))
        self.assertEqual("D", lex.grade(pair := ("期权", "qi'quan"), {}, {pair: (["personal-vocabulary"], [])}))
        self.assertEqual("E", lex.grade(pair, {}, {}))
        self.assertEqual("A", lex.grade(pair, {"期权": 5000}, {}))
        self.assertEqual("B", lex.grade(pair, {"期权": 150}, {}))
        for pair, floor in lex.MODERN_FLOORS.items():
            self.assertEqual(floor, lex.rank(pair, {}, {}))
            self.assertGreater(lex.rank(pair, {pair[0]: 100000}, {}), floor)
        for unsafe in ("词\u200b语", "词\x7f语"):
            with self.assertRaises(ValueError):
                lex.normal(unsafe, "ci'yu")

    def test_domain_pairs_are_attested_and_unique(self):
        curated, counts, _ = lex.overlay()
        self.assertTrue(lex.MODERN_FLOORS.keys() <= curated.keys())
        self.assertFalse(lex.REJECT_PAIRS.intersection(curated))
        pairs = set()
        domains = set()
        for row in lex.lines(Path(__file__).parent/"tests"/"domains.tsv"):
            word, reading, domain = row.split("\t")
            pair = lex.normal(word, reading)
            self.assertNotIn(pair, pairs)
            self.assertIn(pair, curated)
            pairs.add(pair)
            domains.add(domain)
        self.assertEqual(22, len(domains))
        self.assertGreaterEqual(len(pairs), 44)
        self.assertGreaterEqual(sum(counts.values()), len(curated))

    def test_shipped_projections(self):
        with tempfile.TemporaryDirectory() as tmp:
            lex.compile_runtime(Path(tmp))
            for file in ("manifest.json", "full.slx", "readings.tsv"):
                self.assertEqual(lex.digest(lex.DEST/file), lex.digest(Path(tmp)/file))


if __name__ == "__main__":
    unittest.main()
