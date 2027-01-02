# SPDX-License-Identifier: LGPL-2.1-or-later
"""Compare two locally compiled editors on CS2W without logging any sentence."""
import argparse
import base64
from collections import Counter, defaultdict
import json
from pathlib import Path
import subprocess

from corpus_audit import normalize


def held_out(folder):
    """Filter exact matches and measure overlap against all previously seen inputs."""
    seen = set()
    postings = defaultdict(list)
    sizes = []
    for split in ("train", "val", "test"):
        for line in (folder / (split + ".jsonl")).read_text(encoding="utf-8").splitlines():
            row = json.loads(line)
            text = normalize(row["content"])
            if not text or text in seen:
                continue
            seen.add(text)
            grams = {text[i:i+3] for i in range(len(text)-2)}
            if split == "test":
                hits = Counter(i for gram in grams for i in postings[gram])
                score = max((n / (len(grams) + sizes[i] - n) for i, n in hits.items()), default=0)
                # A one- or two-character utterance has no trigrams.
                yield row["content"], row["ref"], score if grams else 1.0
            for gram in grams:
                postings[gram].append(len(sizes))
            sizes.append(len(grams))


def distance(left, right):
    row = list(range(len(right) + 1))
    for i, a in enumerate(left, 1):
        col = [i]
        for j, b in enumerate(right, 1):
            col.append(min(col[-1]+1, row[j]+1, row[j-1]+(a != b)))
        row = col
    return row[-1]


def evaluate(classpath, inputs):
    source = Path(__file__).with_name("EvalBridge.java")
    payload = b"".join(base64.b64encode(x.encode()) + b"\n" for x in inputs)
    result = subprocess.run(["java", "-cp", classpath, str(source)], input=payload,
                            stdout=subprocess.PIPE, timeout=180, check=True)
    outputs = []
    for text, line in zip(inputs, result.stdout.splitlines(), strict=True):
        flag, draft = line.split(b"\t")
        if flag not in (b"false", b"true"):
            raise ValueError("Invalid choice flag")
        outputs.append(base64.b64decode(draft, validate=True).decode() if flag == b"true" else text)
    return outputs


def compare(rows, baseline, candidate):
    totals = {k: Counter() for k in (1.01, 0.7, 0.4, 0.2)}
    for (raw, ref, similarity), old, new in zip(rows, baseline, candidate, strict=True):
        a, b, c = (distance(text, ref) for text in (raw, old, new))
        for limit, stat in totals.items():
            if similarity < limit:
                stat.update(count=1, old_total=b, new_total=c, old_exact=int(b == 0),
                            new_exact=int(c == 0), closer=int(c < b), worse=int(c > b),
                            worse_raw=int(c > a), long=int(len(normalize(raw)) >= 40))
    return {"exact_only" if x > 1 else f"similarity_below_{x}": stats for x, stats in totals.items()}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("data", type=Path)
    parser.add_argument("--baseline", required=True, help="Baseline JVM classpath")
    parser.add_argument("--candidate", required=True, help="New JVM classpath")
    args = parser.parse_args()
    rows = list(held_out(args.data))
    if not rows:
        parser.error("No distinct evaluation inputs")
    texts = [text for text, _, _ in rows]
    print(json.dumps(compare(rows, evaluate(args.baseline, texts),
                            evaluate(args.candidate, texts)), indent=2))
