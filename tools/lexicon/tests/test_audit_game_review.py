"""Synthetic fixtures; no use of unreviewed names as a real dictionary."""
import json
import sys
import tempfile
import unittest
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from audit_game_review import audit


class ReviewAuditTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        base = self.root / 'data/lexicon/games'
        (base / 'review').mkdir(parents=True)
        self.base = base
        (base / 'sources.json').write_text(json.dumps({'sources': {'official': 'https://example.org'}}))
        self.make('entries.tsv', "pack\tword\tpinyin\tcategory\tsource\nroco-world\t迪莫\tdi'mo\tcreature\tofficial\npns\t露西亚\tlu'xi'ya\tcharacter\tofficial\n")
        self.make('review/roco-world-source-candidates.tsv', 'source_pet_id\tcatalog_number\tname\treview_status\npet_1\t001\t迪莫\tneeds_pinyin_review\npet_2\t002\t喵喵\tneeds_pinyin_review\n')
        self.make('review/pns-project-source-candidates.tsv', 'type\tname\tsource_path\treview_status\ncharacter\t露西亚\timages/known.png\tneeds_source_and_pinyin_review\ncoating\t光耀颂赞\timages/candidate.png\tneeds_source_and_pinyin_review\n')

    def make(self, path, content):
        (self.base / path).write_text(content, encoding='utf8')

    def test_backlog_never_promotes(self):
        report, queue = audit(self.root)
        self.assertEqual([item['name'] for item in queue], ['喵喵', '光耀颂赞'])
        self.assertEqual(report['packs']['roco-world']['installed_attested'], 1)
        self.assertEqual(report['packs']['pns']['missing_to_500'], 499)
        self.assertFalse(report['packs']['pns']['safe_to_publish_new_entries'])

    def test_source_not_attested_rejected(self):
        self.make('entries.tsv', "pack\tword\tpinyin\tcategory\tsource\nroco-world\t迪莫\tdi'mo\tcreature\tunknown\n")
        with self.assertRaisesRegex(ValueError, 'Invalid installed entry'):
            audit(self.root)

    def test_duplicate_candidate_rejected(self):
        path = self.base / 'review/roco-world-source-candidates.tsv'
        with path.open('a', encoding='utf8') as stream:
            stream.write('pet_3\t003\t喵喵\tneeds_pinyin_review\n')
        with self.assertRaisesRegex(ValueError, 'Repeated source record'):
            audit(self.root)

    def test_unreviewed_cannot_become_approved_by_status(self):
        path = self.base / 'review/pns-project-source-candidates.tsv'
        self.make('review/pns-project-source-candidates.tsv', path.read_text().replace('needs_source_and_pinyin_review','approved'))
        with self.assertRaisesRegex(ValueError, 'Unexpected candidate status'):
            audit(self.root)


if __name__ == '__main__':
    unittest.main()
