# SPDX-License-Identifier: LGPL-2.1-or-later
import unittest
import tempfile
from pathlib import Path
from run_local_score_audit import inspect_trace, report_path

TRACE='C\t1\t苦不堪言\t-15.31\t1\nP\t1\t-6.83\t-8.48\t-15.31\nC\t2\t可不可以\t-15.33\t3\nP\t2\t-6.85\t-8.48\t-15.33\n'


class ScoreTraceValidationTest(unittest.TestCase):
    def test_both_measured_paths_match(self):
        self.assertEqual(inspect_trace(TRACE,'kbky')[1],[])

    def test_missing_path_fails(self):
        with self.assertRaises(ValueError): inspect_trace(TRACE.replace('P\t2\t-6.85\t-8.48\t-15.33\n',''),'kbky')

    def test_nonfinite_fails(self):
        for value in ('nan','inf','-inf'):
            with self.subTest(value=value),self.assertRaises(ValueError): inspect_trace(TRACE.replace('-15.33',value),'kbky')

    def test_wrong_rescore_fails(self):
        with self.assertRaises(ValueError): inspect_trace(TRACE.replace('P\t2\t-6.85\t-8.48\t-15.33','P\t2\t-6.85\t-8.48\t-17'),'kbky')

    def test_other_query_difference_remains_visible(self):
        _,differences=inspect_trace(TRACE.replace('P\t2\t-6.85\t-8.48\t-15.33','P\t2\t-6.85\t-8.48\t-17'),'other')
        self.assertEqual(differences[0]['rank'],2)

    def test_existing_input_or_report_is_not_overwritten(self):
        with tempfile.TemporaryDirectory() as directory:
            path=Path(directory)/'model'
            path.write_bytes(b'protected')
            with self.assertRaises(FileExistsError): report_path(path,[])
            self.assertEqual(path.read_bytes(),b'protected')

    def test_new_output_in_assets_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory)
            with self.assertRaises(ValueError): report_path(root/'new-file',[root])

    def test_separate_new_report_accepted(self):
        with tempfile.TemporaryDirectory() as directory:
            path=Path(directory)/'new-report.json'
            self.assertEqual(report_path(path,[]),path.resolve())


if __name__=='__main__': unittest.main()
