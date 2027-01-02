# SPDX-License-Identifier: LGPL-2.1-or-later
import unittest

from train_fluency import ROLE, ROLES, examples, features, fit


class FluencyTrainingTest(unittest.TestCase):
    def test_roles_share_context_but_do_not_label_a_span(self):
        self.assertEqual(sum(len(words.split()) for words in ROLES), len(ROLE))
        pairs = [dict(content="但虽然虽然来得晚", disfluency_label="02200000"),
                 dict(content="但如果如果来得晚", disfluency_label="00000000")]
        (a, y), (b, z) = examples(pairs)
        self.assertEqual((1, 0), (y, z))
        shared = {x for x in a if x.startswith("R@")}
        self.assertEqual(3, len(shared))
        self.assertEqual(shared, {x for x in b if x.startswith("R@")})
        self.assertIn("RW虽然", a)
        self.assertNotIn("RW虽然", b)

    def test_exclude_ambiguous_words_and_pauses_from_pooling(self):
        for word, kind in [("把", "R"), ("给", "R"), ("在", "R"), ("那个", "F")]:
            self.assertFalse(any(x.startswith("R@") for x in features(word * 2, 0, word, kind)))

    def test_residual_fit_takes_frozen_lexical_score_into_account(self):
        data = [(("R", "R@1"), label) for label in (0, 0, 1, 1)]
        self.assertEqual({}, fit(data))
        prior = {"R": 200}
        correction = fit(data, prior)
        self.assertEqual({"R": 200}, prior)
        self.assertEqual({"R@1"}, set(correction))
        self.assertLess(correction["R@1"], 0)
