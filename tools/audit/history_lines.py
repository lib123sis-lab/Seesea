"""Classify every text line in history_review.py's inventory, preserving scope and location.

This is a review queue. A classification never implies a human sign-off or authorizes deletion.
"""
import collections
import csv
import gzip
import json
from pathlib import Path
import re
import subprocess
import sys

DECL = re.compile(rb'\b(?:fun|def|class|object|interface|function|struct|enum|trait)\s+([A-Za-z_]\w*)')
RULES = [
    ('remove', rb'\b(?:deleteRecursively|removeRecursively|removeAll|unlink|rmtree|delete|Remove-Item)\b'),
    ('storage', rb'\b(?:renameTo|moveTo|copyTo|copyRecursively|filesDir|noBackupFilesDir|openFileOutput)\b'),
    ('text', rb'\b(?:commitText|setComposingText|finishComposingText|setPrimaryClip|deleteSurroundingText)\b'),
    ('migration', rb'\b(?:legacy|obsolete|deprecated|migrate\w*|removePreference)\b'),
    ('deferral', rb'\b(?:TODO|FIXME|XXX|HACK|Ignore|Disabled)\b'),
    ('lifecycle', rb'\b(?:onDetached|onDestroy|dispose|onFinishInput|onStartInput|cancel|launch|postDelayed)\b'),
    ('recovery', rb'\b(?:catch|except|runCatching|getOrNull|getOrDefault)\b'),
]
PATTERNS = [(key, re.compile(pattern, re.I)) for key, pattern in RULES]
TARGETS = re.compile(b'|'.join(pattern for _, pattern in RULES), re.I)


def classify(line):
    if not line.strip():
        return 'empty'
    if TARGETS.search(line):
        return '+'.join(key for key, pattern in PATTERNS if pattern.search(line))
    if line.lstrip().startswith((b'//',b'#',b'/*',b'*',b'<!--')):
        return 'comment'
    return 'declaration' if DECL.search(line) else 'other'


def run(folder):
    current = {}
    for item in subprocess.check_output(['git','ls-files','-s','-z']).split(b'\0'):
        if item:
            meta, path = item.split(b'\t',1)
            current[path.decode()] = meta.split()[1].decode()
    stats = collections.Counter()
    versions = collections.Counter()
    csv.field_size_limit(16*1024*1024)
    with (folder/'code.csv').open(encoding='utf-8-sig') as source, \
            gzip.open(folder/'line-index.csv.gz','wt',encoding='utf8',newline='') as dest, \
            subprocess.Popen(['git','cat-file','--batch'], stdin=subprocess.PIPE, stdout=subprocess.PIPE) as proc:
        out = csv.writer(dest)
        out.writerow(['path','blob','scope','line','nearest_declaration','review_category'])
        for record in csv.DictReader(source):
            path, blob = record['path'], record['blob']
            if not record['lines']:
                versions['nontext'] += 1
                continue
            scope = 'staged' if current.get(path) == blob else 'changed' if path in current else 'removed'
            versions[scope] += 1
            proc.stdin.write((blob+'\n').encode())
            proc.stdin.flush()
            info = proc.stdout.readline().split()
            if info[:2] != [blob.encode(),b'blob']:
                raise ValueError(blob)
            data = proc.stdout.read(int(info[2]))
            if proc.stdout.read(1) != b'\n':
                raise EOFError(blob)
            rows = data.splitlines()
            if len(rows) != int(record['lines']):
                raise ValueError(blob)
            name = ''
            for i, row in enumerate(rows, 1):
                match = DECL.search(row)
                if match:
                    name = match[1].decode()
                category = classify(row)
                stats[scope+':'+category] += 1
                out.writerow((path,blob,scope,i,name,category))
        proc.stdin.close()
        if proc.wait() != 0:
            raise RuntimeError('git cat-file')
    result = dict(versions=versions, lines=sum(stats.values()), categories=stats)
    (folder/'line-summary.json').write_text(json.dumps(result,indent=2,sort_keys=True),encoding='utf8')
    print(versions, result['lines'])


if __name__ == '__main__':
    run(Path(sys.argv[1]))
