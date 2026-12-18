"""Compare paired FcitxTest capture and rerank files. Only shipped fixture texts are expected."""
import argparse
import csv
from pathlib import Path


def load(path):
    rows = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        code, target, raw, final = line.split("\t")
        if code in rows or not code or not target:
            raise ValueError(f"Invalid replay row for {code}")
        rows[code] = target, raw, final
    return rows


def rank(word, choices):
    return choices.index(word) + 1 if word in choices else 0


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("directory", type=Path)
    folder = cli.parse_args().directory
    before = load(folder / "four.tsv")
    after = load(folder / "rerank.tsv")
    if not before or before.keys() != after.keys():
        raise ValueError("Unpaired reading sets")
    metrics = []
    with (folder / "four-results.csv").open("w", newline="", encoding="utf-8-sig") as out:
        writer = csv.writer(out)
        writer.writerow(["全拼", "参照词", "原生名次", "初次合并名次", "复测名次", "原生前三", "初次合并前三", "复测前三"])
        for code, (target, raw, merged) in before.items():
            if after[code][:2] != (target, raw):
                raise ValueError(f"Native list changed for {code}")
            lists = [s.split("|") for s in (raw, merged, after[code][2])]
            ranks = [rank(target, choices) for choices in lists]
            metrics.append(ranks)
            writer.writerow([code, target, *ranks, *(" · ".join(v[:3]) for v in lists)])
    print("N", len(metrics))
    for label, ranks in zip(["native", "merge", "replay"], zip(*metrics)):
        print(label, "top1", ranks.count(1), "top3", sum(0 < i <= 3 for i in ranks))
    print("lost top1", sum(b == 1 and c != 1 for a, b, c in metrics))


if __name__ == "__main__":
    main()
