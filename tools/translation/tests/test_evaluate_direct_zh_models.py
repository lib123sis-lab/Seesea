"""D09 model evidence gate tests: synthetic reports, never inference quality scores."""
import sys
import unittest
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from evaluate_direct_zh_models import evaluate

LANGS = ["JA", "FR", "DE", "RU", "KO"]


def fixtures():
    cases=[]
    for i in range(100):
        language=LANGS[i%5]
        source,target=("ZH",language) if (i//5)%2==0 else (language,"ZH")
        cases.append({"id":f"case-{i:03d}","source":source,"target":target,
                      "text":f"synthetic-{i}", "concepts":"fixture"})
    report={
        "model":{"sha256":"a"*64,"revision":"fixture-revision","license":"fixture-only",
                 "direct_only":True,"uses_pivot":False,"runner_version":"synthetic-1"},
        "results":[{"id":c["id"],"source":c["source"],"target":c["target"],
                   "input":c["text"],"output":"synthetic-output"} for c in cases],
    }
    return {"cases":cases},report


class DirectModelEvidenceTest(unittest.TestCase):
    def test_no_human_review_cannot_promote(self):
        cases,report=fixtures()
        result=evaluate(cases,report)
        self.assertEqual(result["cases"],100)
        self.assertEqual(len(result["directions"]),10)
        self.assertFalse(result["safe_to_enable_in_app"])
        self.assertEqual(result["not_reviewed"],100)

    def test_full_synthetic_approval_is_logic_only(self):
        cases,report=fixtures()
        for output in report["results"]:
            output["human_review"]={"adequate":True,"reviewer_id":"fixture-reviewer"}
        result=evaluate(cases,report)
        self.assertTrue(result["passed_review_record_gate"])
        self.assertFalse(result["safe_to_enable_in_app"])
        self.assertIn("not evidence",result["note"])

    def test_reject_missing_case_and_pivot(self):
        cases,report=fixtures()
        report["results"].pop()
        with self.assertRaisesRegex(ValueError,"every regression case"):
            evaluate(cases,report)
        cases,report=fixtures()
        report["model"]["uses_pivot"]=True
        with self.assertRaisesRegex(ValueError,"provenance"):
            evaluate(cases,report)

    def test_reject_unreliable_and_mismatched_output(self):
        cases,report=fixtures()
        report["results"][0]["output"]="<unk>"
        with self.assertRaisesRegex(ValueError,"untrusted model output"):
            evaluate(cases,report)
        cases,report=fixtures()
        report["results"][3]["target"]="EN"
        with self.assertRaisesRegex(ValueError,"match fixed direct"):
            evaluate(cases,report)

    def test_reject_integer_instead_of_human_boolean(self):
        cases,report=fixtures()
        report["results"][0]["human_review"]={"adequate":1,"reviewer_id":"synthetic"}
        with self.assertRaisesRegex(ValueError,"Malformed human review"):
            evaluate(cases,report)

    def test_reject_review_failure_or_provenance_not_present(self):
        cases,report=fixtures()
        for output in report["results"]:
            output["human_review"]={"adequate":True,"reviewer_id":"synthetic"}
        report["results"][19]["human_review"]["adequate"]=False
        self.assertFalse(evaluate(cases,report)["safe_to_enable_in_app"])
        report["model"]["sha256"]=""
        with self.assertRaisesRegex(ValueError,"provenance"):
            evaluate(cases,report)


if __name__ == "__main__":
    unittest.main()
