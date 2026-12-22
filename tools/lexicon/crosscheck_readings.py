"""Triage uncertain readings with an independent table. Never promote guesses to training."""
import collections
import csv
import json
from pathlib import Path
import re
import sys
import unicodedata

from pypinyin import pinyin, Style


def classify(word, spelling):
    letters = ''.join(c for c in word if not unicodedata.category(c).startswith(('P', 'Z')))
    if not re.fullmatch('[一-鿿]+', letters):
        return 'mixed_script'
    parts = spelling.split("'")
    if len(parts) != len(letters):
        return 'length'
    choices = pinyin(letters, style=Style.NORMAL, heteronym=True, errors='default')
    if len(choices) == len(parts) and all(s in readings for s, readings in zip(parts, choices)):
        return 'listed'
    # Phrase-aware dictionaries may omit alternate readings. Keep polyphones separate.
    if all(s in pinyin(c, style=Style.NORMAL, heteronym=True)[0] for c, s in zip(letters, parts)):
        return 'character_only'
    return 'unresolved'


def main(folder):
    counts = collections.Counter()
    with (folder/'review.tsv').open(encoding='utf8') as src, (folder/'crosscheck.tsv').open(
            'w', encoding='utf8', newline='') as dest:
        writer = csv.writer(dest, delimiter='\t', lineterminator='\n')
        for word, spelling, reason in csv.reader(src, delimiter='\t'):
            result = classify(word, spelling)
            counts[result] += 1
            writer.writerow((word, spelling, reason, result))
    print(json.dumps(counts, sort_keys=True))


if __name__ == '__main__':
    main(Path(sys.argv[1]))
