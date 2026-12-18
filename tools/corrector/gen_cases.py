#!/usr/bin/env python3
"""Generate the 200-sentence Chinese spelling-correction evaluation set (plus a clean control set).

The set is synthetic by design: every case is one hand-written template with exactly one
same-pinyin / same-shape confusion at a known offset, combined with a prefix and a suffix so the
model sees varied context. Keeping the gold spans exact is what makes detection P/R/F1 and the
false-change rate measurable; the cases live under app/src/test/resources so a JVM test or a human
reviewer can reuse them.

`--clean` writes the same 200 sentences with the gold character restored; running the evaluator on
that file measures false changes on already-correct text (gold is empty by definition).

Usage:
  python3 tools/corrector/gen_cases.py            # csc_cases.jsonl
  python3 tools/corrector/gen_cases.py --clean    # csc_clean_cases.jsonl
"""
from __future__ import annotations

import argparse
import json
import os

# (wrong, right, template). The template contains exactly one {w} at the error position and must be
# ungrammatical with `wrong` and natural with `right`; ambiguous pairs (e.g. 必需/必须, 那里/哪里
# in "你去那里") are left out on purpose so the gold label is always defensible.
PAIRS = [
    ("门", "们", "他{w}都很高兴。"),
    ("在", "再", "我{w}次检查了一遍。"),
    ("做", "作", "这是他的{w}品。"),
    ("的", "得", "他跑{w}很快。"),
    ("那", "哪", "你{w}里不舒服？"),
    ("以", "已", "我{w}经吃过了。"),
    ("应", "因", "{w}为下雨了。"),
    ("象", "像", "他长得很{w}他爸爸。"),
    ("圆", "园", "公{w}里很安静。"),
    ("带", "戴", "他{w}上了帽子。"),
    ("座", "坐", "请{w}下。"),
    ("帐", "账", "我记了一笔{w}。"),
    ("分", "份", "这是一{w}礼物。"),
    ("己", "已", "我{w}经到了。"),
    ("即", "既", "{w}然你来了，就坐吧。"),
    ("度", "渡", "我们一起{w}过了河。"),
    ("绝", "决", "我{w}定去。"),
    ("蜜", "密", "这是秘{w}。"),
    ("历", "厉", "他很{w}害。"),
    ("炼", "练", "我在{w}习。"),
]

PREFIXES = ["", "说真的，", "其实，", "刚才", "我想说，", "你知道吗，", "无论如何，", "总之，", "老实说，", "不过，"]
SUFFIXES = ["。", "！", "？", "。谢谢。", "。对吧？", "。别担心。", "。就这样。", "。明白了。", "。好吗？", "（真的）。"]


def make_cases() -> list[dict]:
    cases = []
    case_id = 0
    for wrong, right, template in PAIRS:
        body = template.rstrip("。！？")
        for index in range(10):
            text = PREFIXES[index] + body.format(w=wrong) + SUFFIXES[index]
            gold = {"start": text.index(wrong), "wrong": wrong, "right": right}
            cases.append({"id": case_id, "text": text, "gold": [gold], "pair": f"{wrong}->{right}"})
            case_id += 1
    return cases


def clean_variant(case: dict) -> dict:
    text = case["text"]
    for gold in case["gold"]:
        text = text[: gold["start"]] + gold["right"] + text[gold["start"] + 1 :]
    return {"id": case["id"], "text": text, "gold": [], "pair": case["pair"], "clean": True}


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--clean", action="store_true", help="write the clean control set")
    parser.add_argument(
        "--out",
        default=os.path.join(
            os.path.dirname(__file__), "..", "..", "app", "src", "test", "resources",
            "corrector", "csc_cases.jsonl",
        ),
    )
    args = parser.parse_args()

    cases = [clean_variant(case) for case in make_cases()] if args.clean else make_cases()
    os.makedirs(os.path.dirname(os.path.abspath(args.out)), exist_ok=True)
    with open(args.out, "w", encoding="utf-8") as handle:
        for case in cases:
            handle.write(json.dumps(case, ensure_ascii=False) + "\n")
    print(f"wrote {len(cases)} cases to {args.out}")


if __name__ == "__main__":
    main()
