import tempfile
from pathlib import Path
import unittest
import sys
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from candidate_layers_audit import audit, load_customphrase, load_native


class CandidateLayersAuditTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.native = self.root / 'native.tsv'
        self.phrases = self.root / 'customphrase'
        self.native.write_text('kbky\t1\t苦不堪言\t-15.3116\nkbky\t2\t可不可以\t-15.3305\n'
                               'xiexie\t1\t谢谢\t-12.9\n', encoding='utf-8')
        self.phrases.write_text('# system defaults\nkbky,1=可不可以\n', encoding='utf-8')

    def test_native_rank_does_not_override_customphrase_order(self):
        r = audit(self.native, self.phrases, 'kbky', '可不可以')
        self.assertEqual(2, r['native_libime_probe']['target_rank'])
        self.assertEqual('苦不堪言', r['native_libime_probe']['top_candidate'])
        self.assertEqual(.0189, r['native_libime_probe']['score_gap_from_first'])
        self.assertTrue(r['bundled_customphrase_rules']['target_has_enabled_order_one'])
        self.assertIsNone(r['android_final_candidate_rank'])
        self.assertFalse(r['final_rank_verified'])

    def test_no_native_match_still_requires_final_engine_verification(self):
        self.assertFalse(audit(self.native, self.phrases, 'nih', '你好')['final_rank_verified'])

    def test_disabled_customphrase_is_not_treated_as_enabled(self):
        self.phrases.write_text('kbky,-1=可不可以\nkbky,1=别项\n', encoding='utf-8')
        rules = load_customphrase(self.phrases, 'kbky', '可不可以')
        self.assertEqual([-1], rules['target_orders'])
        self.assertFalse(rules['target_has_enabled_order_one'])

    def test_ranking_order_collision_is_reported_not_auto_repaired(self):
        self.phrases.write_text('kbky,1=可不可以\nkbky,1=看不看呀\n', encoding='utf-8')
        self.assertTrue(load_customphrase(self.phrases, 'kbky', '可不可以')['order_one_collisions'])

    def test_duplicate_native_rank_fails_closed(self):
        self.native.write_text('kbky\t1\t苦不堪言\t-15.3\nkbky\t1\t可不可以\t-15.4\n', encoding='utf-8')
        with self.assertRaisesRegex(ValueError, 'conflicting'):
            load_native(self.native, 'kbky', '可不可以')

    def test_missing_first_rank_fails_closed(self):
        self.native.write_text('kbky\t2\t可不可以\t-15.3\n', encoding='utf-8')
        with self.assertRaisesRegex(ValueError, 'missing first'):
            load_native(self.native, 'kbky', '可不可以')

    def test_nonfinite_score_rejected(self):
        self.native.write_text('kbky\t1\t可不可以\tnan\n', encoding='utf-8')
        with self.assertRaisesRegex(ValueError, 'non-finite'):
            load_native(self.native, 'kbky', '可不可以')

    def test_unrelated_private_rules_are_not_leaked(self):
        self.phrases.write_text('kbky,1=可不可以\nsecret,1=Sensitive data should never print\n', encoding='utf-8')
        self.assertNotIn('Sensitive', str(audit(self.native, self.phrases, 'kbky', '可不可以')))

    def test_invalid_query_rejected(self):
        with self.assertRaisesRegex(ValueError, 'ASCII lowercase'):
            audit(self.native, self.phrases, '../../kbky', '可不可以')

    def test_wrong_native_tsv_shape_rejected(self):
        self.native.write_text('kbky\t1\t可不可以\n', encoding='utf-8')
        with self.assertRaisesRegex(ValueError, 'invalid native TSV'):
            load_native(self.native, 'kbky', '可不可以')


if __name__ == '__main__':
    unittest.main()
