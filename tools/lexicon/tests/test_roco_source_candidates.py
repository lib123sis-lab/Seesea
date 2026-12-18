"""Only validates staged source names; does NOT claim phonetic or APK coverage."""
import csv
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
DATA = ROOT / "data/lexicon/games/review/roco-world-source-candidates.tsv"

class RocoSourceCandidates(unittest.TestCase):
    def test_catalogue_names_are_deduplicated_and_unshipped(self):
        lines = DATA.read_text(encoding="utf-8").splitlines()
        self.assertTrue(lines[0].startswith("# Source: 洛克王国世界 WIKI"))
        self.assertIn("CC BY-SA 4.0", "\n".join(lines[:7]))
        rows = list(csv.DictReader((line for line in lines if not line.startswith("#")), delimiter="\t"))
        self.assertGreaterEqual(len(rows), 500)
        self.assertEqual(len(rows), len({r["name"] for r in rows}))
        self.assertEqual(len(rows), len({r["source_pet_id"] for r in rows}))
        self.assertEqual({"source_pet_id", "catalog_number", "name", "review_status"}, set(rows[0]))
        for row in rows:
            self.assertRegex(row["source_pet_id"], r"^pet_\d{6}$")
            self.assertTrue(row["name"] and not any(ch.isspace() for ch in row["name"]))
            self.assertEqual(row["review_status"], "needs_pinyin_review")
        self.assertIn("迪莫", {r["name"] for r in rows})
        self.assertIn("武斗酷猫", {r["name"] for r in rows})

if __name__ == "__main__":
    unittest.main()
