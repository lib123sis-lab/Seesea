"""Non-shipping Roco pronunciation review, using pinned pypinyin in Android CI."""
import csv
import importlib.util
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
SCRIPT = ROOT / "tools/lexicon/review_roco_pinyin.py"
spec = importlib.util.spec_from_file_location("review_roco_pinyin", SCRIPT)
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)

class RocoReview(unittest.TestCase):
    def test_candidates_are_sourced_and_review_status_is_explicit(self):
        records = list(module.suggestions())
        self.assertEqual(504, len(records))
        self.assertEqual(504, len({r[2] for r in records}))
        by_name = {row[2]: row for row in records}
        self.assertEqual("wu'dou'ku'mao", by_name["武斗酷猫"][3])
        self.assertEqual("previously_attested", by_name["武斗酷猫"][4])
        self.assertEqual("di'mo", by_name["迪莫"][3])
        self.assertEqual("previously_attested", by_name["迪莫"][4])
        self.assertTrue(all(row[4] in {
            "previously_attested", "needs_manual_review", "needs_spelling_or_symbol_review"
        } for row in records))
        self.assertEqual(484, sum(row[4] == "previously_attested" for row in records))
        self.assertEqual(20, sum(row[4].startswith("needs_") for row in records))

    def test_explicit_decisions_work_without_automatic_pinyin(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "decisions.tsv"
            path.write_text("source_pet_id\tname\tpinyin\treview_status\tevidence\tnotes\n"
                            "pet_000024\t蒲公英娃娃\tpu'gong'ying'wa'wa\tagent_reading_reviewed\thttps://dict.revised.moe.edu.tw/dictView.jsp?ID=26429\t蒲公英词读音核验，娃娃逐字审校；非官方游戏配音证据\n", encoding="utf-8")
            rows = {row[2]: row for row in module.suggestions(decisions=path, auto_pinyin=False)}
            self.assertEqual("pu'gong'ying'wa'wa", rows["蒲公英娃娃"][3])
            self.assertEqual("agent_reading_reviewed", rows["蒲公英娃娃"][4])
            self.assertEqual("previously_attested", rows["迪莫"][4])
            self.assertEqual("needs_manual_review", rows["卡瓦重"][4])
            self.assertEqual("", rows["卡瓦重"][3])

    def test_bad_decisions_cannot_promote_unknown_or_mismatched_names(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "decisions.tsv"
            header = "source_pet_id\tname\tpinyin\treview_status\tevidence\tnotes\n"
            valid = "pet_000024\t蒲公英娃娃\tpu'gong'ying'wa'wa\tagent_reading_reviewed\thttps://example.org/dictionary\treading reviewed\n"
            for row in [valid.replace("pet_000024", "pet_999999"), valid.replace("蒲公英娃娃", "虚构名"),
                        valid.replace("pu'gong'ying'wa'wa", "pu'ying"), valid.replace("https://example.org/dictionary", ""),
                        valid.replace("agent_reading_reviewed", "reviewed"), valid + valid]:
                path.write_text(header + row, encoding="utf-8")
                with self.subTest(row=row), self.assertRaises(ValueError):
                    list(module.suggestions(decisions=path, auto_pinyin=False))

    def test_staged_batch_has_explicit_per_name_evidence_and_keeps_doubtful_readings_pending(self):
        path = ROOT / "data/lexicon/games/review/roco-world-reading-decisions-20261023.tsv"
        candidates_before = module.CANDIDATES.read_bytes()
        entries_before = module.EXISTING.read_bytes()
        decisions = module.reviewed_decisions(path, module.source_rows())
        records = list(module.suggestions(decisions=path, auto_pinyin=False))
        by_name = {row[2]: row for row in records}
        self.assertEqual(504, len(records))
        self.assertEqual(459, sum(row[4] == "agent_reading_reviewed" for row in records))
        self.assertEqual(11, sum(row[4] == "previously_attested" for row in records))
        self.assertEqual(34, sum(row[4].startswith("needs_") for row in records))
        self.assertTrue(all(decisions[row[2]]["evidence"] and decisions[row[2]]["notes"]
                            for row in records if row[4] == "agent_reading_reviewed"))
        self.assertEqual("xing'guang'shi", by_name["星光狮"][3])
        self.assertEqual("jing'wei'xie", by_name["晶尾蝎"][3])
        self.assertEqual("nv'wang'feng", by_name["女王蜂"][3])
        for name in ["卡瓦重", "爪爪", "炮米花", "粉星仔", "乖乖鹄", "权杖-V"]:
            if name == "爪爪": name = "徘徊爪爪"
            self.assertEqual("", by_name[name][3])
            self.assertTrue(by_name[name][4].startswith("needs_"))
        self.assertEqual(candidates_before, module.CANDIDATES.read_bytes())
        self.assertEqual(entries_before, module.EXISTING.read_bytes())
        staged = ROOT / "data/lexicon/games/review/roco-world-pronunciation-review-20261023.tsv"
        with staged.open(encoding="utf-8", newline="") as source:
            saved = list(csv.DictReader(source, delimiter="\t"))
        self.assertEqual(records, [tuple(row[key] for key in ["source_pet_id", "catalog_number", "name", "proposed_pinyin", "review_status"]) for row in saved])

if __name__ == "__main__":
    unittest.main()
