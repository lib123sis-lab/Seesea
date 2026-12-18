# SPDX-License-Identifier: LGPL-2.1-or-later
import importlib.util
import json
from pathlib import Path
import unittest

SOURCE = Path(__file__).resolve().parents[1] / 'focused_download_dictionary_diagnostic.py'
spec = importlib.util.spec_from_file_location('focused_dictionary_diagnostic', SOURCE)
diagnostic = importlib.util.module_from_spec(spec)
spec.loader.exec_module(diagnostic)

class FocusedDictionaryDiagnosticTest(unittest.TestCase):
    """Synthetic parser fixtures, never reported as real libime candidate evidence."""
    def test_unicode_quotes_scores_and_missing_target_roundtrip(self):
        cases = [{'input': 'jxs', 'target': '继续说'}, {'input': 'mc', 'target': '没错'}]
        rows = diagnostic.parse_output('#\t0\n1\t带"引号\\测试\t-3.5\n2\t继续说\t-4\n#\t1\n1\t其它\t-2\n', cases)
        restored = json.loads(json.dumps(rows, ensure_ascii=False, allow_nan=False))
        self.assertEqual(2, restored[0]['rank'])
        self.assertEqual('带"引号\\测试', restored[0]['candidates'][0]['word'])
        self.assertIsNone(restored[1]['rank'])
        self.assertEqual(-4, restored[0]['score'])

    def test_malformed_native_output_fails_closed(self):
        for output in ['1\t词\t-2\n', '#\t1\n', '#\t0\n2\t词\t-2\n',
                       '#\t0\n1\t词\tnan\n', '#\t0\n1\t词\t-inf\n', '#\t0\n#\t1\n']:
            with self.subTest(output=output), self.assertRaises((AssertionError, ValueError)):
                diagnostic.parse_output(output, [{'input': 'test', 'target': '词'}])

    def test_diagnostic_does_not_accept_more_than_probe_limit(self):
        output = '#\t0\n' + ''.join(f'{rank}\t词{rank}\t-2\n' for rank in range(1, 22))
        with self.assertRaises(AssertionError):
            diagnostic.parse_output(output, [{'input': 'test', 'target': '词'}])

if __name__ == '__main__':
    unittest.main()
