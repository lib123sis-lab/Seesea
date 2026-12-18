#!/usr/bin/env python3
# SPDX-License-Identifier: LGPL-2.1-or-later
"""Inventory preserved submodule declarations without choosing upstream revisions."""
import argparse
import configparser
import json
from pathlib import Path
import subprocess

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--git', default='git')
parser.add_argument('--output', type=Path)
args = parser.parse_args()
root = Path(__file__).resolve().parents[2]
config = configparser.ConfigParser()
config.read(root / '.gitmodules', encoding='utf-8')
index = subprocess.check_output([args.git, '-C', str(root), 'ls-files', '--stage'], text=True)
pins = {}
for line in index.splitlines():
    metadata, path = line.split('\t', 1)
    mode, sha, stage = metadata.split()
    if mode == '160000' and stage == '0':
        pins[path] = sha
baseline = {item['path']: item['commit'] for item in json.loads((root / 'tools/native70/lock.json').read_text(encoding='utf-8'))['modules']}
entries = []
for section in config.sections():
    path = config[section]['path']
    directory = root / path
    entries.append({
        'path': path, 'upstream': config[section]['url'],
        'pinnedCommit': pins.get(path), 'baselineCommit': baseline.get(path),
        'hasSourceFiles': directory.is_dir() and any(directory.iterdir()),
        'recoveryAction': 'verify upstream baseline against reconstructed libraries using tools/native70/audit.py',
    })
report = {
    'sourceCommit': subprocess.check_output([args.git, '-C', str(root), 'rev-parse', 'HEAD'], text=True).strip(),
    'baselineLocked': sum(e['baselineCommit'] is not None for e in entries),
    'declared': len(entries), 'pinned': sum(e['pinnedCommit'] is not None for e in entries),
    'present': sum(e['hasSourceFiles'] for e in entries), 'submodules': entries,
    'precompiledNativeLibraries': sum(len(list((root / base / 'jniLibs/arm64-v8a').glob('*.so'))) for base in ('app/src/main','tools/full-voice')),
    'fullNativeSourceRebuildVerified': False,
}
serialized = json.dumps(report, ensure_ascii=False, indent=2) + '\n'
if args.output:
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(serialized, encoding='utf-8')
print(serialized)
