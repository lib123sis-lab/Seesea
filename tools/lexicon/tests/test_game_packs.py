import csv
import hashlib
import importlib.util
import json
import re
import shutil
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
DATA = ROOT/'data/lexicon/games'
spec = importlib.util.spec_from_file_location('game_prepare', ROOT/'tools/lexicon/prepare_game_packs.py')
prepare = importlib.util.module_from_spec(spec)
spec.loader.exec_module(prepare)

class GamePacks(unittest.TestCase):
    def test_expansion_entries_are_separate_and_match_distribution(self):
        rows = list(csv.DictReader((DATA/'entries.tsv').read_text(encoding='utf-8').splitlines(), delimiter='\t'))
        for pack, source, count in [('pns', 'pns-wiki-zspms-20261104', 3051),
                                    ('roco-world', 'roco-wiki-nrc-20261104', 3252)]:
            entries = [row for row in rows if row['pack'] == pack]
            self.assertEqual(count, sum(row['source'] == source for row in entries))
            self.assertEqual(len(entries), len({row['word'] for row in entries}))
            lines = (DATA/f'{pack}.txt').read_text(encoding='utf-8').splitlines()
            self.assertCountEqual([(r['word'], r['pinyin'], '0') for r in entries],
                                  [tuple(line.rsplit(maxsplit=2)) for line in lines])


    def test_pns_has_500_reviewed_non_alias_names_and_original_readings(self):
        rows=list(csv.DictReader((DATA/'entries.tsv').read_text(encoding='utf-8').splitlines(), delimiter='\t'))
        pns={row['word']:row['pinyin'] for row in rows if row['pack']=='pns' and row['source'] != 'pns-wiki-zspms-20261104'}
        self.assertGreaterEqual(len({word.replace('·','').replace('：','') for word in pns}),500)
        reviewed=list(csv.DictReader((DATA/'review/pns-primary-reviewed-20261023.tsv').read_text(encoding='utf-8').splitlines(), delimiter='\t'))
        self.assertEqual(pns,{row['word']:row['pinyin'] for row in reviewed})
        self.assertEqual("fu'xiao'chang'shi",pns['拂晓长誓'])
        self.assertEqual("hui'du'qi'shi",pns['灰都骑士'])
        self.assertNotIn('伽拉忒亚',pns)

    def test_roco_threshold_has_per_entry_review_and_excludes_unresolved_names(self):
        rows = list(csv.DictReader((DATA/'entries.tsv').read_text(encoding='utf-8').splitlines(), delimiter='\t'))
        roco = {row['word']: row['pinyin'] for row in rows if row['pack'] == 'roco-world' and row['source'] != 'roco-wiki-nrc-20261104'}
        self.assertGreaterEqual(len(roco), 500)
        reviewed = list(csv.DictReader((DATA/'review/roco-primary-reviewed-20261023.tsv').read_text(encoding='utf-8').splitlines(), delimiter='\t'))
        self.assertEqual(roco, {row['word']: row['pinyin'] for row in reviewed})
        for name in ['卡瓦重', '粉星仔', '徘徊爪爪', '权杖-V', '石石']:
            self.assertNotIn(name, roco)

    def test_sources_spelling_and_neutral_weights(self):
        sources = json.loads((DATA/'sources.json').read_text(encoding='utf-8'))
        with (DATA/'entries.tsv').open(encoding='utf-8') as stream:
            rows = list(csv.DictReader(stream, delimiter='\t'))
        self.assertGreaterEqual(len(rows), 60)
        for row in rows:
            self.assertIn(row['source'], sources['sources'])
            if row['source']=='pns-user-authorized-20261023':
                self.assertEqual({'permission':'user-declared','sourceMap':'local-only','scope':'text-names-and-annotations'},sources['confidentialSources'][row['source']])
                self.assertIn('confidential',sources['sources'][row['source']])
            else:
                self.assertTrue(sources['sources'][row['source']].startswith('https://'))
            self.assertEqual(len(re.findall('[\u4e00-\u9fff]', row['word'])), len(row['pinyin'].split("'")))
        manifest = json.loads((DATA/'manifest.json').read_text(encoding='utf-8'))
        self.assertEqual(0, manifest['nativeScore'])
        for pack in manifest['packs']:
            self.assertFalse(pack['defaultEnabled'])
            text = (DATA/(pack['id']+'.txt')).read_bytes()
            self.assertEqual(pack['textSha256'], hashlib.sha256(text).hexdigest())
            self.assertTrue(all(line.endswith(' 0') for line in text.decode().splitlines()))

    def test_game_name_uniqueness_independent_of_spelling(self):
        with (DATA/'entries.tsv').open(encoding='utf-8') as source:
            rows = list(csv.DictReader(source, delimiter='\t'))
        names = [(row['pack'], row['word']) for row in rows]
        self.assertEqual(len(names), len(set(names)))

    def test_regeneration_is_byte_identical_without_private_history(self):
        old = prepare.DATA
        try:
            with tempfile.TemporaryDirectory() as d:
                prepare.DATA = Path(d)
                for name in ('entries.tsv','sources.json'): shutil.copyfile(DATA/name, prepare.DATA/name)
                prepare.prepare()
                for name in ('manifest.json','regression.json','roco-world.txt','pns.txt'):
                    self.assertEqual((DATA/name).read_bytes(), (prepare.DATA/name).read_bytes())
        finally: prepare.DATA = old

if __name__ == '__main__': unittest.main()
