import tempfile,unittest,sys,json
from pathlib import Path
ROOT=Path(__file__).resolve().parents[3]
sys.path.insert(0,str(ROOT/'tools/lexicon'))
from prepare_hotwords import prepare

class Hotwords(unittest.TestCase):
    def test_real_selection_preserves_user_approval_basis(self):
        with tempfile.TemporaryDirectory() as folder:
            out=Path(folder)
            report=prepare(ROOT/'data/lexicon/hotwords/historical-approved-20261023.tsv',ROOT/'app/src/main/assets/dictionaries/hotwords.tsv',out)
            self.assertEqual(85,report['historicalIncluded']);self.assertEqual(539,report['inputRecords']);self.assertEqual(526,report['nativeEntries'])
            self.assertEqual(73,report['historicalSourceVerified']);self.assertEqual(12,report['historicalUserApproved'])
            text=(out/'hotwords-cn.txt').read_text(encoding='utf-8')
            self.assertIn("摩登 mo'deng 0\n",text);self.assertIn("甄嬛体 zhen'huan'ti 0\n",text)
            self.assertIn("做人要厚道 ",text)
            self.assertFalse(report['systematicAnnualCoverage'])
            evidence=json.loads((out/'source-records.json').read_text(encoding='utf-8'))
            self.assertTrue(all(row['evidence'] for row in evidence))
            approved=next(r for r in evidence if r['word']=='做人要厚道')
            self.assertEqual('user-approved-source-not-independently-verified',approved['evidence'][0]['review_basis'])

    def test_same_key_dedup_without_losing_source_periods(self):
        with tempfile.TemporaryDirectory() as folder:
            root=Path(folder);history=root/'history.tsv';current=root/'current.tsv'
            history.write_text('word\tpinyin\tperiod_start\tperiod_end\tsource_url\tevidence_note\n热词\tre ci\t1920\t1939\thttps://example.test/source\tbroad era\n',encoding='utf-8')
            current.write_text('2026\t热词\tre ci\n',encoding='utf-8')
            report=prepare(history,current,root/'out')
            self.assertEqual(1,report['nativeEntries']);self.assertEqual(1,report['duplicateKeys'])
            data=json.loads((root/'out/source-records.json').read_text(encoding='utf-8'))
            self.assertEqual(2,len(data[0]['evidence']))

if __name__=='__main__':unittest.main()
