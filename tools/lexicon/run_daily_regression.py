#!/usr/bin/env python3
# SPDX-License-Identifier: LGPL-2.1-or-later
"""Measure an actual libime executable. Never substitutes text lookup for native candidates."""
import argparse
import hashlib
import json
import math
from pathlib import Path
import subprocess
import time

# The native-daily CI compiles tools/lexicon/candidate_probe_v056.cpp (NBest=20).
# Do not confuse it with tests/native/ranking.cpp, a separate 10-result probe.
NATIVE_PROBE_CANDIDATE_LIMIT = 20

def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

def parse_native_output(output, target):
    """Read the actual host probe's ordered top-20 candidate trace emitted by candidate_probe_v056.cpp."""
    rank, score = None, None
    rows = output.splitlines()
    if len(rows) > NATIVE_PROBE_CANDIDATE_LIMIT:
        raise ValueError('Native probe emitted more candidates than declared limit')
    for expected, line in enumerate(rows, 1):
        fields = line.split('\t')
        if len(fields) != 3:
            raise ValueError('Malformed native candidate line')
        number, word, raw_score = fields
        if not number.isdecimal() or int(number) != expected or not word:
            raise ValueError('Out-of-order native candidate ranking')
        try:
            value = float(raw_score)
        except ValueError as error:
            raise ValueError('Invalid native candidate score') from error
        if not math.isfinite(value):
            raise ValueError('Non-finite native candidate score')
        if word == target and rank is None:
            rank, score = expected, value
    return rank, score

def metrics(rows):
    first = sum(r['rank'] == 1 for r in rows)
    observed = sum(r['rank'] is not None for r in rows)
    return {'inputs': len(rows), 'targetFirstCount': first,
            'targetFirstRate': first / len(rows) if rows else 0.0,
            'targetInTop20Count': observed,
            'probeCandidateLimit': NATIVE_PROBE_CANDIDATE_LIMIT}

def run(probe, assets, daily, fixture, extras=()):
    results = []
    for case in fixture['cases']:
        started = time.perf_counter()
        output = subprocess.check_output([str(probe), str(assets), str(daily), case['input'], *map(str, extras)], text=True, timeout=30)
        elapsed = (time.perf_counter() - started) * 1000
        rank, score = parse_native_output(output, case['target'])
        # Record only fixture words/numeric ranks; do not publish unrelated candidate content.
        results.append({**case, 'rank': rank, 'score': score, 'processElapsedMs': elapsed})
    return results

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--probe', type=Path, required=True)
    parser.add_argument('--assets', type=Path, required=True)
    parser.add_argument('--before', type=Path, required=True)
    parser.add_argument('--after', type=Path, required=True)
    parser.add_argument('--fixture', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    for path in (args.probe, args.before, args.after, args.fixture):
        if not path.is_file():
            parser.error(f'Required real native test input is missing: {path}')
    fixture = json.loads(args.fixture.read_text(encoding='utf-8'))
    if len(fixture['cases']) < 100:
        parser.error('At least 100 inputs required')
    before = run(args.probe.resolve(), args.assets.resolve(), args.before.resolve(), fixture)
    after = run(args.probe.resolve(), args.assets.resolve(), args.after.resolve(), fixture)
    changes = [{ 'id': b['id'], 'input': b['input'], 'target': b['target'], 'before': b['rank'], 'after': a['rank'] }
               for b, a in zip(before, after) if b['rank'] != a['rank']]
    report = {'executed': True, 'engine': 'actual separately built Linux libime probe; not Android device',
              'personalHistory': 'not loaded; system packaged supplemental dictionary only',
              'probeSha256': digest(args.probe), 'fixtureSha256': digest(args.fixture),
              'beforeDictionarySha256': digest(args.before), 'afterDictionarySha256': digest(args.after),
              'languageModelSha256': digest(args.assets/'usr/share/libime/zh_CN.lm'),
              'beforeMetrics': metrics(before), 'afterMetrics': metrics(after), 'rankChanges': changes,
              'before': before, 'after': after, 'deviceVerified': False}
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2)+'\n', encoding='utf-8')
    print(json.dumps({k: report[k] for k in ('beforeMetrics','afterMetrics','rankChanges','deviceVerified')}, ensure_ascii=False, indent=2))

if __name__ == '__main__':
    main()
