#!/usr/bin/env python3
"""Check genuine Chinese↔language inference evidence before any optional offline model is promoted.

Input: a JSON report produced by a real model runner; this tool never fabricates outputs
or tries to translate text. Tests of this file are NOT model-inference tests.
"""
import argparse
import json
import re
from pathlib import Path

LANGUAGES = {"JA", "FR", "DE", "RU", "KO"}
SHA = re.compile(r"[0-9a-f]{64}\Z")
ROOT = Path(__file__).resolve().parents[2]
CASES = ROOT / "data/translation/regression/direct-chinese.json"


def evaluate(reference, evidence):
    cases = reference["cases"]
    expected = {case["id"]: case for case in cases}
    if len(expected) != len(cases) or len(expected) < 100:
        raise ValueError("Invalid reference regression set")
    if not all(
        ((case["source"] == "ZH" and case["target"] in LANGUAGES) or
         (case["target"] == "ZH" and case["source"] in LANGUAGES))
        for case in cases
    ):
        raise ValueError("Reference contains unsupported or pivot directions")
    model = evidence.get("model", {})
    if (not SHA.fullmatch(model.get("sha256", "")) or
        not model.get("revision") or
        not model.get("license") or
        model.get("direct_only") is not True or
        model.get("uses_pivot") is not False or
        not model.get("runner_version")):
        raise ValueError("Actual model provenance/direct inference evidence missing")
    results = evidence.get("results")
    if not isinstance(results, list) or len(results) != len(cases):
        raise ValueError("Model must generate a result for every regression case")
    indexed = {}
    for row in results:
        case_id = row.get("id")
        if case_id not in expected or case_id in indexed:
            raise ValueError("Unrecognized or duplicate regression output id")
        case = expected[case_id]
        if (row.get("source") != case["source"] or
            row.get("target") != case["target"] or
            row.get("input") != case["text"]):
            raise ValueError("Source/target/input no longer match fixed direct case")
        output = row.get("output")
        if (not isinstance(output,str) or not output.strip() or
            len(output)>8000 or "<unk>" in output or "\ufffd" in output):
            raise ValueError("Missing, malformed or untrusted model output")
        human = row.get("human_review")
        if human is not None and (not isinstance(human,dict) or
                                  type(human.get("adequate")) is not bool or
                                  not human.get("reviewer_id")):
            raise ValueError("Malformed human review evidence")
        indexed[case_id] = row
    known = sum(bool(row.get("human_review")) for row in results)
    approved = sum(row.get("human_review",{}).get("adequate") is True for row in results)
    failed = sum(row.get("human_review",{}).get("adequate") is False for row in results)
    return {
        "model_sha256": model["sha256"],
        "cases": len(cases),
        "directions": sorted({f"{r['source']}->{r['target']}" for r in results}),
        "human_reviewed": known,
        "human_accepted": approved,
        "human_rejected": failed,
        "not_reviewed": len(results)-known,
        "passed_review_record_gate": known == len(results) and failed == 0,
        "safe_to_enable_in_app": False,  # Requires independent inference/Android/rights checks; never decided from arbitrary JSON.
        "note": "Even a green fixture is not evidence of Android inference, model packaging, license sufficiency or device quality; inspect model runner and provenance independently."
    }


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--reference",type=Path,default=CASES)
    parser.add_argument("--evidence",type=Path,required=True)
    parser.add_argument("--out",type=Path)
    args=parser.parse_args()
    evaluation=evaluate(
        json.loads(args.reference.read_text(encoding="utf-8")),
        json.loads(args.evidence.read_text(encoding="utf-8")))
    rendered=json.dumps(evaluation,ensure_ascii=False,indent=2)+"\n"
    if args.out:
        args.out.parent.mkdir(parents=True,exist_ok=True)
        args.out.write_text(rendered,encoding="utf-8")
    print(rendered)
    if not evaluation["passed_review_record_gate"]:
        raise SystemExit(2)


if __name__ == "__main__":
    main()
