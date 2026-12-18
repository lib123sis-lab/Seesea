import tempfile,sys,unittest,json
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from prepare_rime_clean import prepare
class CleanRime(unittest.TestCase):
 def test_preserves_only_upstream_keys_and_existing_weights(self):
  with tempfile.TemporaryDirectory() as folder:
   p=Path(folder);up=p/'base.yaml';native=p/'native.txt'
   up.write_text("# header\n...\n# 注释\tfoo\t1\n你好\tni hao\t15\n罕词\than ci\t5\n",encoding='utf-8')
   native.write_text("你好 ni'hao -2.375\n热词 re'ci 0\n",encoding='utf-8')
   r=prepare(up,native,p/'out')
   self.assertEqual(2,r['sourceUniqueKeys']);self.assertEqual(1,r['retainedEntries'])
   self.assertEqual(1,r['excludedNonSourceEntries']);self.assertEqual(1,r['unmappedEntries'])
   self.assertEqual("你好 ni'hao -2.375\n",(p/'out/modern-cn.txt').read_text(encoding='utf-8'))
   self.assertEqual('罕词',json.loads((p/'out/unmapped.json').read_text(encoding='utf-8'))[0]['word'])
if __name__=='__main__':unittest.main()
