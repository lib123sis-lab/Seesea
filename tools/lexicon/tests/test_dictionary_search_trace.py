# SPDX-License-Identifier: LGPL-2.1-or-later
import sys
from pathlib import Path
import unittest
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from trace_dictionary_search import parse_output


class SearchTraceTest(unittest.TestCase):
    def test_target_beyond_top20_is_not_reported_missing(self):
        text = '#\t0\t90\n'+''.join(f'{i}\t词{i}\t-10.1234567\n' for i in range(1, 21))+'87\t继续说\t-15.3275003\n'
        row = parse_output(text, [{'input': 'jxs', 'target': '继续说'}])[0]
        self.assertEqual(row['targetRankAnywhere'], 87)
        self.assertEqual(row['candidateCount'], 90)
        self.assertEqual(row['targetScore'], -15.3275003)

    def test_missing_target_and_corrupt_trace(self):
        case = [{'input': 'mc', 'target': '没错'}]
        self.assertIsNone(parse_output('#\t0\t1\n1\t名称\t-13\n', case)[0]['targetRankAnywhere'])
        for text in ['#\t0\t1\n2\t名称\t-13\n', '#\t0\t1\n1\t名称\tnan\n', '#\t0\t2\n1\t名称\t-13\n', '#\t1\t0\n']:
            with self.assertRaises(AssertionError):
                parse_output(text, case)


if __name__ == '__main__':
    unittest.main()
