import importlib.util
from pathlib import Path
import unittest

TOOL = Path(__file__).resolve().parents[1] / "dictionaries.py"
spec = importlib.util.spec_from_file_location("dictionaries", TOOL)
d = importlib.util.module_from_spec(spec)
spec.loader.exec_module(d)


class DictionaryTests(unittest.TestCase):
    def test_no_raw_counts_are_used_as_scores(self):
        self.assertEqual(d.normalize("可不可以 ke'bu'ke'yi 2000000\n隐私 yin'si 1200\n"), "可不可以 ke'bu'ke'yi 0\n隐私 yin'si 0\n")

    def test_roundtrip_rejects_wrong_weight_even_when_words_match(self):
        with self.assertRaises(ValueError):
            d.verify_roundtrip("你好 ni'hao 0\n", "你好 ni'hao 2000000\n")

    def test_roundtrip_allows_order_and_float_format_change(self):
        d.verify_roundtrip("你好 ni'hao 0\n我 wo 0\n", "我 wo 0.0\n你好 ni'hao 0\n")

    def test_nonfinite_score_rejected(self):
        with self.assertRaises(ValueError):
            d.normalize("你好 ni'hao nan\n")

    def test_collision_retains_all_members(self):
        self.assertEqual(d.collisions([("怎么做", "zen'me'zuo"), ("怎么走", "zen'me'zou")]), {"zmz": ["怎么做", "怎么走"]})


if __name__ == "__main__":
    unittest.main()
