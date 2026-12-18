"""Regression checks for source-backed PNS review suggestions, not a shipping dictionary."""
import importlib.util
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
script = ROOT / "tools/lexicon/review_pns_pinyin.py"
spec = importlib.util.spec_from_file_location("review_pns_pinyin", script)
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)

class PNSReview(unittest.TestCase):
    def test_rows_are_complete_unique_and_review_only(self):
        rows = list(module.rows())
        self.assertEqual(137, len(rows))
        self.assertEqual(len(rows), len({(r[0], r[1]) for r in rows}))
        self.assertEqual({"character", "frame", "coating"}, {r[0] for r in rows})
        self.assertTrue(all(r[4].startswith("resource/base/image/人物索引/") for r in rows))
        self.assertTrue(all(r[3] in {
            "previously_attested", "needs_manual_review", "needs_spelling_or_symbol_review"
        } for r in rows))
        # The installed pack has expanded; every uninstalled suggestion must still stay pending.
        known=module.attested()
        self.assertTrue(any(r[3]=="needs_manual_review" for r in rows))
        for row in rows:
            if row[1] in known:
                self.assertEqual((known[row[1]],"previously_attested"),(row[2],row[3]))
            else:
                self.assertIn(row[3],{"needs_manual_review","needs_spelling_or_symbol_review"})
        lookup = {(r[0], r[1]): r for r in rows}
        self.assertEqual("bi'an'ka", lookup[("character", "比安卡")][2])
        self.assertEqual("previously_attested", lookup[("character", "比安卡")][3])
        self.assertEqual("needs_spelling_or_symbol_review", lookup[("character", "21号")][3])

if __name__ == "__main__":
    unittest.main()
