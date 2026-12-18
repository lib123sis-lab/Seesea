#!/usr/bin/env python3
"""Check native payloads, export a redistributable resource inventory and grade UI tap logs."""
import argparse
import csv
import hashlib
import itertools
import pathlib
import zipfile
from collections import defaultdict

def inventory(apk, baseline, dest):
    prefix = 'lib/arm64-v8a/'
    groups = defaultdict(list)
    def digest(z, item):
        sha = hashlib.sha256()
        with z.open(item) as stream:
            for block in iter(lambda: stream.read(1024*1024), b''):
                sha.update(block)
        return sha.hexdigest()
    with zipfile.ZipFile(apk) as z, zipfile.ZipFile(baseline) as old:
        libs = {s for s in z.namelist() if s.startswith(prefix) and s.endswith('.so')}
        expected = {s for s in old.namelist() if s.startswith(prefix) and s.endswith('.so')}
        if not expected or libs != expected:
            raise ValueError(f'ARM64 set changed {libs ^ expected}')
        if len(z.namelist()) != len(set(z.namelist())):
            raise ValueError('duplicate APK paths')
        with dest.open('w', newline='', encoding='utf-8-sig') as f:
            writer = csv.writer(f)
            writer.writerow(['path','unpacked_bytes','packed_bytes','sha256','license_review'])
            for entry in sorted(z.infolist(), key=lambda e: -e.compress_size):
                if entry.is_dir():
                    continue
                name = entry.filename
                sha = digest(z, entry)
                if name in libs and sha != digest(old, name):
                    raise ValueError('ARM64 changed: ' + name)
                if name.startswith(('lib/', 'assets/', 'res/')):
                    writer.writerow([name,entry.file_size,entry.compress_size,sha,'pending'])
                    groups[sha,entry.file_size].append(name)
        print('bytes', apk.stat().st_size, 'delta', apk.stat().st_size-baseline.stat().st_size,
              'unchanged arm64',len(libs))
        for (_, size), entries in groups.items():
            if len(entries)>1 and size>=65536:
                print('duplicate',size,entries)

def evaluate(logs, cases, minimum):
    rows = defaultdict(list)
    expected = cases.read_text(encoding='utf-8-sig').splitlines()
    seen = set()
    for path in logs:
        lines = path.read_text(encoding='utf-8-sig').splitlines()
        if not lines or lines[-1].strip() != 'INSTRUMENTATION_CODE: 0':
            raise ValueError(f'incomplete run {path}')
        for line in lines:
            line = line.removeprefix('INSTRUMENTATION_STATUS: stream=')
            if not line.startswith('ROW\t'):
                continue
            _, seq, layout, spelling, target, code, taps, preview, strip, grid, actual, ms = line.split('\t')
            n = int(seq)
            if n in seen or n < 0 or expected[n].split('\t') != [layout,spelling,target,code,taps]:
                raise ValueError(f'mismatched case {seq}')
            seen.add(n)
            visible = list(dict.fromkeys(filter(None,(strip+'|'+grid).split('|'))))
            hit = visible.index(target)+1 if target in visible else 0
            rows[layout,spelling].append((hit==1,0<hit<=5,not visible,actual==target))
            if not hit or actual != target:
                print('inspect',seq,layout,spelling,target,hit,actual)
    passed = True
    for layout, spelling in itertools.product(['26','9'], ['full','mixed','initial']):
        group = rows[layout,spelling]
        count = len(group)
        if count < minimum or not count:
            passed = False
        if not count:
            continue
        first, five, empty, selected = map(sum,zip(*group))
        target = {'26':{'full':99,'mixed':93,'initial':95},'9':{'full':97,'mixed':85,'initial':90}}
        passed &= (five*100 >= target[layout][spelling]*count and empty*1000 < count and selected==count)
        if spelling == 'full':
            passed &= first*100 >= (96 if layout=='26' else 90)*count
        print(layout, spelling, 'cases',count,'top1',first,'visible5',five,'empty',empty,'committed',selected)
    if not passed:
        raise SystemExit('Insufficient samples or missed target')

if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    tasks = parser.add_subparsers(dest='action', required=True)
    audit = tasks.add_parser('inventory')
    for key in ('apk','baseline','dest'):
        audit.add_argument(key,type=pathlib.Path)
    taps = tasks.add_parser('taps')
    taps.add_argument('cases',type=pathlib.Path)
    taps.add_argument('logs',type=pathlib.Path,nargs='+')
    taps.add_argument('--minimum',type=int,default=1000,help='Minimum cases per layout and spelling')
    args = parser.parse_args()
    if args.action=='inventory':
        inventory(args.apk,args.baseline,args.dest)
    else:
        evaluate(args.logs,args.cases,args.minimum)
