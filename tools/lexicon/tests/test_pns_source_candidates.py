"""Source-only name inventory; no claim these are ready for production."""
import csv
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
SOURCE = ROOT / "data/lexicon/games/review/pns-project-source-candidates.tsv"

class PNSSourceCandidates(unittest.TestCase):
    def test_source_name_inventory_remains_review_only(self):
        content = SOURCE.read_text(encoding="utf-8").splitlines()
        self.assertIn("MAA_Punish", content[0])
        records = list(csv.DictReader((line for line in content if not line.startswith("#")), delimiter="\t"))
        self.assertGreaterEqual(len(records), 100)
        self.assertEqual(len(records), len({(r["type"], r["name"]) for r in records}))
        self.assertEqual({"character", "frame", "coating"}, {r["type"] for r in records})
        for row in records:
            self.assertEqual("needs_source_and_pinyin_review", row["review_status"])
            self.assertTrue(row["source_path"].startswith("resource/base/image/人物索引/"))
            self.assertNotIn("\n", row["name"])
            self.assertTrue(row["name"])
        self.assertIn("比安卡", {r["name"] for r in records if r["type"] == "character"})

if __name__ == "__main__":
    unittest.main()
