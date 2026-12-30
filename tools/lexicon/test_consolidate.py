# SPDX-License-Identifier: LGPL-2.1-or-later
import sqlite3
from pathlib import Path
import tempfile
import unittest

import consolidate as c
import seesea_lexicon as lex


class MasterTest(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(':memory:')
        self.addCleanup(self.db.close)
        self.db.executescript("""
            CREATE TABLE origins(mask INTEGER PRIMARY KEY, source TEXT, sha256 TEXT);
            INSERT INTO origins VALUES(1,'native','');
            CREATE TABLE packs(mask INTEGER PRIMARY KEY, export_sha256 TEXT, info TEXT);
            CREATE TABLE pack_order(mask INTEGER,position INTEGER,word TEXT,reading TEXT,weight TEXT);
            CREATE TABLE entries(word TEXT,reading TEXT,sources INTEGER,native_score TEXT,
                frequency INTEGER,PRIMARY KEY(word,reading)) WITHOUT ROWID;
            INSERT INTO entries VALUES('长大','zhang''da',1,'-2',100);
        """)
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.path = Path(temp.name) / 'export.txt'
        self.path.write_text("长大 zhang'da 3\n长大 chang'da 1\n", encoding='utf8')

    def test_sources_dont_multiply_weights_or_collapse_readings(self):
        for name in ('one','two'):
            c.add_pack(self.db,dict(id=name,sha256='test',entryCount=2),self.path)
        self.assertEqual([(6,None,0),(7,'-2',100)],self.db.execute(
            'SELECT sources,native_score,frequency FROM entries ORDER BY reading').fetchall())
        self.assertEqual(4,self.db.execute('SELECT count(*) FROM pack_order').fetchone()[0])

    def test_native_projection_preserves_original_scores(self):
        self.db.executescript("""
            CREATE VIEW native_export AS SELECT word,reading,native_score FROM entries WHERE sources & 1;
            INSERT INTO entries VALUES('专名','zhuan''ming',128,NULL,17);
        """)
        c.add_pack(self.db,dict(id='test',sha256='test',entryCount=2),self.path)
        output = self.path.with_name('native.txt')
        lex.export_native(self.db,output)
        self.assertEqual("长大 zhang'da -2\n",output.read_text('utf8'))
        with self.assertRaises(FileExistsError):
            lex.export_native(self.db,output)

    def test_both_catalog_counts_checked(self):
        for field in ('entryCount','entries'):
            with self.assertRaises(ValueError):
                c.add_pack(self.db,dict(id=field,sha256='test',**{field:3}),self.path)

    def test_long_names_and_reading_variants(self):
        overlay, _, _ = lex.overlay()
        for word, code in [
            ('卡拉马佐夫',"ka'la'ma'zuo'fu"),
            ('格露莘卡',"ge'lu'shen'ka"), ('格鲁申卡',"ge'lu'shen'ka"),
            ('卡捷琳娜',"ka'jie'lin'na"), ('阿廖沙',"a'liao'sha"), ('费奥多尔',"fei'ao'duo'er"),
            ('伊万费奥多罗维奇',"yi'wan'fei'ao'duo'luo'wei'qi"),
            ('阿列克塞费奥多罗维奇卡拉马佐夫',"a'lie'ke'sai'fei'ao'duo'luo'wei'qi'ka'la'ma'zuo'fu")]:
            self.assertIn('verified-vocabulary',overlay[word,code][0])
            self.assertLessEqual(len(lex.digits(code)),40)

    def test_empty_category_replays_identically(self):
        self.db.executescript("""
            PRAGMA user_version=1;
            CREATE TABLE metadata(name TEXT,value TEXT);
            INSERT INTO metadata VALUES('sourceRows','{"common-readings":1}'),('inputs','{}');
            CREATE TABLE full_order(position INTEGER,word TEXT,reading TEXT);
            CREATE TABLE overlay_order(position INTEGER,word TEXT,reading TEXT,labels TEXT);
            CREATE TABLE aliases(code TEXT,word TEXT,reading TEXT);
            INSERT INTO overlay_order VALUES(1,'长大','zhang''da','');
            UPDATE entries SET sources=16,frequency=0;
        """)
        import json
        lex.compile_runtime(self.path.parent,self.db)
        data = json.loads((self.path.parent/'manifest.json').read_text('utf8'))
        self.assertEqual({'E':1},data['overlayTiers'])


if __name__=='__main__':
    unittest.main()
