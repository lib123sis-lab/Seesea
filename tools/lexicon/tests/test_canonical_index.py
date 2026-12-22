import struct
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from calibrate_readings import reading_fixes, recover
from unified_training import ASSETS
from canonical_index import bits, bucket, keyboard


class IndexTests(unittest.TestCase):
    def test_hotword_and_voice_sources_do_not_restore_mistyped_readings(self):
        fixes = reading_fixes()
        phrases = (ASSETS/'ranking/common-phrases.tsv').read_text(encoding='utf8').splitlines()
        self.assertIn("bieji\t别急", phrases)
        self.assertIn("biejie\t别急", phrases)
        merged = dict(row.split("\t")[:2] for row in
                      (ASSETS/'hotword/merged.tsv').read_text(encoding='utf8').splitlines()
                      if row and not row.startswith('#'))
        for (word, old), corrected in fixes.items():
            if word in merged:
                self.assertEqual(corrected.replace("'", ""), merged[word], word)
        for name in ('cn.tsv', 'cn-hq.tsv'):
            for row in (ASSETS/'voice/rules'/name).read_text(encoding='utf8').splitlines():
                if not row or row.startswith('#'):
                    continue
                spelling, word = row.split("\t")[:2]
                if word in merged and any(term == word for term, _ in fixes):
                    self.assertEqual(merged[word], spelling, word)

    def test_unique_complete_reading_only(self):
        table = {'甲': ('xi', 'xia'), '乙': ('an', 'n')}
        self.assertIsNone(recover('甲乙', 'xian', table))
        self.assertIsNone(recover('甲丙', 'xian', table))
        self.assertIsNone(recover('甲乙', 'xianx', table))
        self.assertIsNone(recover('甲乙', "xi'an", table))
        self.assertEqual("xia'an", recover('甲乙', 'xiaan', table))

    def test_keyboard_rank_and_offsets(self):
        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp)/'test.bin'
            body = 'ab\t甲\t乙'.encode()
            data = struct.pack('>III', 2, 0, len(body)) + body
            p.write_bytes(data)
            self.assertEqual([('ab', '甲', 0), ('ab', '乙', 1)], list(keyboard(p)))
            for invalid in (b'', data[:-1], data + b'x', b'\xff'*8,
                            struct.pack('>III', 2, 0, 1) + b'a'):
                p.write_bytes(invalid)
                with self.assertRaises(ValueError):
                    list(keyboard(p))

    def test_bit_boundaries_and_bad_bucket(self):
        self.assertEqual([31, 0, 3], list(bits(bytes([248, 6]), 5, 3)))
        for data in (b'', bytes(32)):
            with self.assertRaises(ValueError):
                list(bucket(data))
