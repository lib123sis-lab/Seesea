import importlib.util
from pathlib import Path
import tempfile
import unittest

PATH = Path(__file__).resolve().parents[1] / 'prepare_thuocl.py'
spec = importlib.util.spec_from_file_location('thuocl', PATH)
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)

class ThuoclConversion(unittest.TestCase):
    def test_bom_padding_and_invalid_df_do_not_discard_words(self):
        with tempfile.TemporaryDirectory() as temp:
            source = Path(temp) / 'THUOCL_food.txt'
            source.write_text('\ufeff 你好 \t 20 \n丁香\t125472s\n词语\t\n', encoding='utf-8')
            rows = list(module.read_source(source))
            self.assertEqual(['你好', '丁香', '词语'], [r['word'] for r in rows])
            self.assertEqual([20, None, None], [r['df'] for r in rows])
            self.assertEqual('125472s', rows[1]['rawDF'])

    def test_complete_categories_required_and_duplicate_key_preserved_once(self):
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            data = base / 'data'
            data.mkdir()
            with self.assertRaises(FileNotFoundError):
                module.prepare(base, base/'output', lambda word: ['ni', 'hao'])
            for category in module.CATEGORIES:
                (data/f'THUOCL_{category}.txt').write_text('你好\t10\n', encoding='utf-8')
            (data/'THUOCL_IT.txt').write_text('你好\t11\n不明 词\t1\n', encoding='utf-8')
            report = module.prepare(base, base/'output', lambda word: ['ni', 'hao'])
            self.assertEqual(12, report['sourceRows'])
            self.assertEqual(1, report['nativeEntries'])
            self.assertEqual(10, report['duplicateKeys'])
            self.assertEqual(1, report['unsupportedRows'])
            self.assertFalse(report['humanPronunciationReviewed'])
            self.assertEqual('你好 ni\'hao -3\n', (base/'output/thuocl-cn.txt').read_text(encoding='utf-8'))
            self.assertTrue((base/'output/unsupported.tsv').is_file())
            self.assertEqual('你好\t11\n不明 词\t1\n', (data/'THUOCL_IT.txt').read_text(encoding='utf-8'))

    def test_context_correction_preserves_source_df_and_marks_review_scope(self):
        with tempfile.TemporaryDirectory() as temp:
            base=Path(temp);(base/'data').mkdir()
            for category in module.CATEGORIES:
                (base/'data'/f'THUOCL_{category}.txt').write_text('重试\t14481\n',encoding='utf-8')
            report=module.prepare(base,base/'out',lambda word:['zhong','shi'],
                corrections={'重试':{'pinyin':"chong'shi",'reason':'重新尝试','reference':'pinned-source'}})
            self.assertEqual("重试 chong'shi -3\n",(base/'out/thuocl-cn.txt').read_text(encoding='utf-8'))
            self.assertEqual(1,report['contextReadingCorrections'])
            import json
            row=json.loads((base/'out/source-records.jsonl').read_text(encoding='utf-8'))
            self.assertEqual('context-reviewed-source-aligned',row['readingStatus'])
            self.assertEqual(14481,row['sources'][0]['df'])
            self.assertFalse(report['humanPronunciationReviewed'])

    def test_explicit_numeric_readings_preserve_original_word_and_df(self):
        with tempfile.TemporaryDirectory() as temp:
            base=Path(temp);(base/'data').mkdir()
            for category in module.CATEGORIES:
                (base/'data'/f'THUOCL_{category}.txt').write_text('你好\t10\n',encoding='utf-8')
            (base/'data/THUOCL_IT.txt').write_text('32位\t63117\nIP地址\t61388\n',encoding='utf-8')
            report=module.prepare(base,base/'out',lambda word:['ni','hao'],numeric_readings={
                '32位':{'pinyin':"san'shi'er'wei",'reason':'整数三十二，位数'}})
            self.assertEqual(1,report['numericReadingEntries'])
            self.assertEqual(0,report['unsupportedRows'])
            self.assertIn("32位 san'shi'er'wei -3\n",(base/'out/thuocl-cn.txt').read_text(encoding='utf-8'))
            import json
            row=next(json.loads(line) for line in (base/'out/source-records.jsonl').read_text().splitlines() if json.loads(line)['word']=='32位')
            self.assertEqual('context-reviewed-numeric-reading',row['readingStatus'])
            self.assertEqual(63117,row['sources'][0]['df'])
            self.assertIn("IP地址 i'p'ni'hao -3", (base/"out/thuocl-cn.txt").read_text(encoding="utf-8"))

    def test_numeric_whitelist_rejects_arbitrary_latin_or_unreadable_keys(self):
        with tempfile.TemporaryDirectory() as temp:
            for word,reading in [('IP地址',"ai'pi'di'zhi"),('32 位',"san'shi'er'wei"),('32位','32wei')]:
                with self.assertRaises(ValueError):
                    module.prepare(Path(temp),Path(temp)/'out',lambda word:[],numeric_readings={word:{'pinyin':reading,'reason':'test'}})

    def test_mixed_latin_han_words_get_letter_run_readings(self):
        tab, nl = chr(9), chr(10)
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp); (base/'data').mkdir()
            for category in module.CATEGORIES:
                (base/'data'/f'THUOCL_{category}.txt').write_text('你好' + tab + '10' + nl, encoding='utf-8')
            (base/'data/THUOCL_IT.txt').write_text(
                'U盘' + tab + '9000' + nl + 'IP地址' + tab + '8000' + nl
                + 'T恤' + tab + '7000' + nl + '机器 学习' + tab + '1' + nl, encoding='utf-8')
            runs = {'盘': ['pan'], '地址': ['di', 'zhi'], '恤': ['xu']}
            report = module.prepare(base, base/'out', lambda word: runs.get(word, ['ni', 'hao']))
            self.assertEqual(3, report['mixedWordEntries'])
            self.assertEqual(1, report['unsupportedRows'])
            written = (base/'out/thuocl-cn.txt').read_text(encoding='utf-8')
            self.assertIn("U盘 u'pan -3" + nl, written)
            self.assertIn("IP地址 i'p'di'zhi -3", written)
            self.assertIn("T恤 t'xu -3" + nl, written)
            import json
            statuses = {json.loads(line)['word']: json.loads(line)['readingStatus']
                        for line in (base/'out/source-records.jsonl').read_text(encoding='utf-8').splitlines()}
            self.assertEqual('machine-inferred-letter-run', statuses['U盘'])
            phrases = (base/'out/thuocl-mixed-customphrase.txt').read_text(encoding='utf-8').splitlines()
            self.assertIn('upan=U盘', phrases)



if __name__ == '__main__':
    unittest.main()
