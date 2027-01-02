import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
import corpus_audit as corpus


class CorpusAuditTest(unittest.TestCase):
    def setUp(self):
        work = TemporaryDirectory()
        self.addCleanup(work.cleanup)
        self.train, self.evaluation = [Path(work.name) / f for f in ("train", "evaluation")]
        self.record = dict(category="daily", raw="明天9点", target="明天9点", family="meet",
                           source="fixture", scope="training", teacher="manual-v1",
                           cleaning="v1", speaker="speaker", recording="rec")

    def check(self, *rows):
        self.train.write_text("".join(json.dumps(row) + "\n" for row in rows))
        self.evaluation.write_text(json.dumps(self.record))
        return corpus.audit(self.train, self.evaluation)

    def test_leaks_and_duplicates(self):
        result = self.check(dict(self.record, raw="明天１０点"),
                            dict(self.record, raw="明天10点。"))
        self.assertFalse(result["checks_passed"])
        self.assertEqual(result["unique"]["daily"], 1)
        for issue in ["duplicate_train", "overlap_family", "overlap_skeleton",
                      "overlap_speaker", "overlap_recording", "review_daily"]:
            self.assertIn(issue, result["violations"])

    def test_unlicensed_or_review_failure(self):
        case = dict(self.record, raw="下周", scope="evaluation", category="unchanged",
                    review=dict(reviewer="a", usable=True, facts_ok=False))
        for issue in ["scope", "fact_error", "changed_control"]:
            self.assertIn(issue, self.check(case)["violations"])
        with self.assertRaises(ValueError):
            self.check(dict(case, review=dict(reviewer="a", usable="true", facts_ok=False)))

    def test_complete_review_and_threshold(self):
        self.assertEqual(sum(corpus.MINIMUM.values()), 600000)
        from unittest.mock import patch
        def build(count):
            return [dict(self.record, raw="核实" + chr(0x4e00+i), family="other",
                         speaker=None, recording=None, review=dict(
                             reviewer="a", usable=i<count, facts_ok=True)) for i in range(200)]
        with patch.object(corpus, "MINIMUM", {"daily": 200}):
            self.assertTrue(self.check(*build(196))["checks_passed"])
            self.assertFalse(self.check(*build(195))["checks_passed"])


if __name__ == "__main__":
    unittest.main()
