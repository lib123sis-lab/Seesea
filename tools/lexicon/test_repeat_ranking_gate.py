#!/usr/bin/env python3
# SPDX-License-Identifier: LGPL-2.1-or-later
import unittest
from repeat_ranking_gate import evaluate

FIXTURE={'cases': [{'input': 'kbky', 'target': '可不可以'}]}


def check(data):
    return evaluate(data, 'original-base', 'experiment', FIXTURE)

def report(ranks):
    return {'reports': [{'repeat': i, 'measurements': {
        'original-base': {'rows': [{'input': 'kbky', 'target': '可不可以', 'rank': 2}]},
        'experiment': {'rows': [{'input': 'kbky', 'target': '可不可以', 'rank': rank}]},
    }} for i, rank in enumerate(ranks)]}


class RepeatRankingGateTest(unittest.TestCase):
    def test_stable_improvement(self):
        result=check(report([1, 1, 1]))
        self.assertTrue(result['accepted'])
        self.assertEqual(result['improvedCases'], 1)

    def test_one_bad_repeat_rejects_despite_equal_first_rate(self):
        result=check(report([2, 3, 2]))
        self.assertFalse(result['accepted'])
        self.assertEqual(result['regressions'][0]['repeat'], 1)

    def test_unstable_even_if_all_repeats_improve(self):
        self.assertFalse(check(report([1, 2, 1]))['accepted'])

    def test_missing_target_is_regression(self):
        self.assertFalse(check(report([2, None, 2]))['accepted'])

    def test_reordered_cases_rejected(self):
        data=report([1, 1, 1])
        data['reports'][1]['measurements']['experiment']['rows'][0]['input']='different'
        with self.assertRaises(ValueError): check(data)

    def test_minimum_three_repeats(self):
        with self.assertRaises(ValueError): check(report([1]))

    def test_common_missing_case_rejected(self):
        fixture={'cases': FIXTURE['cases']+[{'input': 'jtyk', 'target': '今天有空'}]}
        with self.assertRaises(ValueError): evaluate(report([1, 1, 1]), 'original-base', 'experiment', fixture)

    def test_same_configuration_rejected(self):
        with self.assertRaises(ValueError): evaluate(report([1, 1, 1]), 'original-base', 'original-base', FIXTURE)


if __name__ == '__main__': unittest.main()
