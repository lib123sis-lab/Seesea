"""Grouped offline ablation. This does not emit or replace device weights."""
import collections
import hashlib
import json
import math
from train_register import EDITS, features


def corpus():
    for index, (_, _, prefixes, right, literal) in enumerate(EDITS):
        for label, suffixes in enumerate((literal, right)):
            for suffix in suffixes.split():
                fold = hashlib.sha256(suffix.encode()).digest()[0] % 5
                for prefix in prefixes.split():
                    yield index, prefix, suffix, label, fold


def vector(action, left, right, pooled):
    keys = [(action, key) for key in features(left, right)]
    if pooled:
        for size in (1, 2, 3):
            for i in range(len(right)-size+1):
                keys.append(("shared", right[i:i+size]))
    return keys


def evaluate(pooled):
    counts = collections.Counter()
    for held in range(5):
        rows = [(vector(i, l, r, pooled), y, f) for i, l, r, y, f in corpus()]
        weights = collections.Counter()
        for _ in range(40):
            delta = collections.Counter()
            for x, y, fold in rows:
                if fold == held:
                    continue
                residual = y - 1/(1+math.exp(2.8-sum(weights[key] for key in x)))
                for key in x:
                    delta[key] += residual
            for key, change in delta.items():
                weights[key] += .012*change - .005*weights[key]
        for x, y, fold in rows:
            if fold == held:
                suggested = sum(round(weights[key]*128) for key in x) >= 450
                counts[("tn","fp","fn","tp")[2*y + int(suggested)]] += 1
    return dict(counts)


if __name__ == "__main__":
    print(json.dumps({"unit":"unseen right phrase grouped across all edits",
                      "individual":evaluate(False),"pooled":evaluate(True)}))
