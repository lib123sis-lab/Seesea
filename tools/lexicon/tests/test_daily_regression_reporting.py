#!/usr/bin/env python3
# SPDX-License-Identifier: LGPL-2.1-or-later
"""Regression checks for the actual native-daily CI probe (20 results)."""
import importlib.util
import math
from pathlib import Path
from unittest import mock
import unittest

ROOT = Path(__file__).resolve().parents[3]
MODULE = ROOT / 'tools/lexicon/run_daily_regression.py'
spec = importlib.util.spec_from_file_location('native_daily_regression', MODULE)
daily = importlib.util.module_from_spec(spec)
spec.loader.exec_module(daily)


class NativeDailyReportContracts(unittest.TestCase):
    def test_native_daily_ci_compiles_twenty_result_probe(self):
        source = (ROOT / 'tools/lexicon/candidate_probe_v056.cpp').read_text(encoding='utf-8')
        workflow = (ROOT / '.github/workflows/native-daily-regression.yml').read_text(encoding='utf-8')
        self.assertIn('ime.setNBest(20)', source)
        self.assertIn('if(i==20)break', source)
        self.assertIn('tools/lexicon/candidate_probe_v056.cpp -o out/native-daily/candidate-probe', workflow)
        self.assertEqual(20, daily.NATIVE_PROBE_CANDIDATE_LIMIT)

    def test_metric_name_matches_real_visibility(self):
        rows = [{'rank': 1}, {'rank': 10}, {'rank': None}, {'rank': 2}]
        result = daily.metrics(rows)
        self.assertEqual(4, result['inputs'])
        self.assertEqual(1, result['targetFirstCount'])
        self.assertEqual(.25, result['targetFirstRate'])
        self.assertEqual(3, result['targetInTop20Count'])
        self.assertEqual(20, result['probeCandidateLimit'])
        self.assertNotIn('targetInTop10Count', result)

    def test_no_rows_is_safe(self):
        self.assertEqual(0., daily.metrics([])['targetFirstRate'])

    def test_parse_real_ordered_rows(self):
        self.assertEqual((2, -15.3305),
            daily.parse_native_output('1\t苦不堪言\t-15.3116\n2\t可不可以\t-15.3305\n', '可不可以'))

    def test_missing_target_means_not_observed_in_top_twenty(self):
        self.assertEqual((None, None), daily.parse_native_output('1\t其它\t-5\n', '可不可以'))

    def test_twentieth_rank_is_allowed(self):
        output = ''.join(f'{i}\t候选{i}\t-{i}.125\n' for i in range(1, 21))
        self.assertEqual((20, -20.125), daily.parse_native_output(output, '候选20'))

    def test_twenty_first_candidate_is_rejected_as_overflow(self):
        output = ''.join(f'{i}\t候选{i}\t-{i}\n' for i in range(1, 22))
        with self.assertRaisesRegex(ValueError, 'more candidates'):
            daily.parse_native_output(output, '候选21')

    def test_malformed_and_nonfinite_scores_fail(self):
        for output in ['1\t词\tnan\n', '1\t词\tinf\n', '1\t词\tjunk\n',
                       '1\t词\n', '1\t\t-3\n', '2\t词\t-3\n',
                       '1\t词\t-3\n1\t其它\t-4\n']:
            with self.subTest(output=output), self.assertRaises(ValueError):
                daily.parse_native_output(output, '词')

    def test_run_preserves_target_rank_none_instead_of_guessing(self):
        fixture = {'cases': [{'id': 'x', 'input': 'kbky', 'target': '可不可以'}]}
        with mock.patch.object(daily.subprocess, 'check_output', return_value='1\t苦不堪言\t-15.3\n'):
            rows = daily.run(Path('/fake-probe'), Path('/assets'), Path('/daily'), fixture)
        self.assertEqual(None, rows[0]['rank'])
        self.assertEqual(0, daily.metrics(rows)['targetInTop20Count'])

    def test_run_recognizes_rank_two_without_customphrase(self):
        fixture = {'cases': [{'id': 'x', 'input': 'kbky', 'target': '可不可以'}]}
        output = '1\t苦不堪言\t-15.3116\n2\t可不可以\t-15.3305\n'
        with mock.patch.object(daily.subprocess, 'check_output', return_value=output):
            rows = daily.run(Path('/fake-probe'), Path('/assets'), Path('/daily'), fixture)
        self.assertEqual(2, rows[0]['rank'])
        self.assertEqual(-15.3305, rows[0]['score'])
        self.assertEqual(0, daily.metrics(rows)['targetFirstCount'])


if __name__ == '__main__':
    unittest.main()
