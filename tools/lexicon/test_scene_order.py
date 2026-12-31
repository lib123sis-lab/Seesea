# SPDX-License-Identifier: LGPL-2.1-or-later
import io
import json
import unittest
from contextlib import redirect_stdout
from unittest.mock import patch

import train_scene_order as m


class SceneOrderTest(unittest.TestCase):
    # sk is a training code, zk is held out. 张口 shares the held-out code
    # but has no label. It must not supply counts to the validation model.
    rows = [("上课", "shang'ke"), ("时空", "shi'kong"), ("召开", "zhao'kai"),
            ("真空", "zhen'kong"), ("折扣", "zhe'kou"), ("张口", "zhang'kou"),
            ("上空", "shang'kong"), ("上海", "shang'hai")]
    labels = {"上课": 300, "时空": 100, "召开": 300, "真空": 95, "折扣": 90, "上空": 900}

    def train_fixture(self, unigram):
        with patch.object(m.lex, "read_pairs", return_value=iter(self.rows)), \
                patch.object(m.lex, "frequency", return_value=self.labels), \
                patch.object(m, "unigram", return_value=unigram), \
                redirect_stdout(io.StringIO()) as stream:
            score = m.train({"上空"})
        return json.loads(stream.getvalue()), score

    def test_validation_excludes_whole_codes_before_counting_but_export_is_unchanged(self):
        report, score = self.train_fixture({})
        with patch.object(m, "unigram", return_value={}):
            train_only = m.features(["上课", "时空", "上海"])
            all_words = m.features(w for w, _ in self.rows if w != "上空")

        def weights(encode):
            return m.fit([tuple(a-b for a, b in zip(encode("上课"), encode("时空")))])

        self.assertNotEqual(weights(train_only), weights(all_words))
        self.assertEqual(report["weights"], weights(all_words))
        self.assertEqual(score("张口"), round(m.dot(weights(all_words), all_words("张口")), 6))
        self.assertEqual(report["validation_weights"], weights(train_only))
        self.assertEqual((report["train"], report["held_out"]), (1, 2))
        self.assertEqual((report["train_codes"], report["held_out_codes"]), (1, 1))
        self.assertEqual(report["excluded_words"], 4)

    def test_reversing_held_out_labels_never_changes_either_fit(self):
        before, _ = self.train_fixture({"上课": 2})
        with patch.dict(self.labels, {"召开": 95, "真空": 300}):
            after, _ = self.train_fixture({"上课": 2})
        self.assertEqual(before["validation_weights"], after["validation_weights"])
        self.assertEqual(before["weights"], after["weights"])
        self.assertNotEqual(before["pairwise"], after["pairwise"])

    def test_both_missing_requires_two_absent_unigrams_not_a_tie(self):
        report, _ = self.train_fixture({"折扣": 2})
        missing = report["both_missing"]
        self.assertEqual(missing["pairs"], 1)
        self.assertEqual(missing["whole_word"], {"correct": 0, "tied": 1, "accuracy": 0.5})
        self.assertEqual(missing["pairwise"]["accuracy"], 0.0)
        report, _ = self.train_fixture({"真空": 2, "召开": 2})
        self.assertEqual(report["both_missing"]["pairs"], 0)
        self.assertIsNone(report["both_missing"]["pairwise"]["accuracy"])

    def test_source_gloss_and_existing_order_are_preserved(self):
        head = "词语\t拼音\t类别\n上课\tshang'ke\t日常\n"
        first = "上课铃\tshang'ke'ling\t校园"
        second = "下课铃\txia'ke'ling\t校园"
        text = head + m.MARK + first + "\n" + second + "\n"
        ordered = m.reorder(text, lambda word: {"上课铃": 1.1, "下课铃": 1.2}[word])
        self.assertEqual(head + m.MARK + second + "\n" + first + "\n", ordered)
        self.assertEqual(ordered, m.reorder(ordered, lambda word: 0))

    def test_reject_duplicate_and_unsupported(self):
        row = "上课铃\tshang'ke'ling\t校园\n"
        for text in (row + m.MARK + row, m.MARK + row * 2, m.MARK + "上课铃\tshang'ke\t校园\n"):
            with self.assertRaises(ValueError):
                m.reorder(text, lambda word: 1)

    def test_one_spelling_cannot_vote_for_its_own_rank(self):
        data = [("上课", "shang'ke"), ("上课", "shang'ke"), ("时刻", "shi'ke"),
                ("时空", "shi'kong"), ("下课", "xia'ke")]
        scores = {"上课": 600, "时刻": 100, "时空": 120, "下课": 100}
        self.assertEqual(len(list(m.contests(data, scores))), 2)
        self.assertEqual(list(m.contests(data, scores, {"上课"})), [])
        self.assertTrue(m.fit([(1.0,), (0.3,)])[0] > 0)


if __name__ == "__main__":
    unittest.main()
