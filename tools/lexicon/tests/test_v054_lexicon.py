import importlib.util,pathlib,unittest
ROOT=pathlib.Path(__file__).resolve().parents[3]
SPEC=importlib.util.spec_from_file_location('build_v054',ROOT/'tools/lexicon/build_v054.py')
class LexiconTest(unittest.TestCase):
 def test_real_titles_deduplicate_versions_and_exclude_untransliterated_latin(self):
  self.assertTrue(SPEC and SPEC.loader)
  m=importlib.util.module_from_spec(SPEC);SPEC.loader.exec_module(m)
  rows=[{'id':'1','title':'夜曲','artists':[{'name':'周杰倫'}]}, {'id':'2','title':'夜曲','artists':[{'name':'周杰伦'}]}, {'id':'3','title':'Everything In Its Right Place','artists':[{'name':'Radiohead'}]}]
  words=m.music_words(rows)
  self.assertEqual(set(words),{'夜曲','周杰伦'})
 def test_contextual_place_name_pronunciations(self):
  m=importlib.util.module_from_spec(SPEC);SPEC.loader.exec_module(m)
  self.assertEqual(m.spelling('重庆东站'),"chong'qing'dong'zhan")
  self.assertEqual(m.spelling('长沙南站'),"chang'sha'nan'zhan")
  self.assertEqual(m.spelling('吕梁'),"lv'liang")
if __name__=='__main__':unittest.main()
