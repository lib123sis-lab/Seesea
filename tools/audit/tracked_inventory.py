"""Inventory every tracked entry without reading personal/untracked files or following links."""
import csv
import collections
import pathlib
import subprocess
import sys

def git(*args):
    return subprocess.check_output(['git', *args])

def main(out):
    rows = []
    hashes = collections.Counter()
    for entry in git('ls-files','--stage','-z').split(b'\0'):
        if not entry:
            continue
        meta, path = entry.split(b'\t',1)
        mode, oid, stage = meta.decode().split()
        assert stage == '0'
        path = path.decode()
        hashes[oid] += 1
        rows.append((path, mode, oid))
    sizes = subprocess.run(['git','cat-file','--batch-check=%(objectsize)'],
        input=''.join(h+'\n' for _,m,h in rows if m!='160000').encode(),stdout=subprocess.PIPE,check=True)
    sizes = iter(sizes.stdout.splitlines())
    counts = collections.Counter()
    with out.open('w',encoding='utf-8-sig',newline='') as f:
        w = csv.writer(f)
        w.writerow(['path','git mode','object','bytes','identical objects','review category'])
        for path, mode, oid in rows:
            p = pathlib.PurePosixPath(path)
            size = int(next(sizes)) if mode!='160000' else 0
            if mode in ('120000','160000'): group = 'link or submodule'
            elif p.suffix in ('.pyc','.tmp','.bak','.orig','.class','.apk','.idsig') or p.name in ('.DS_Store','Thumbs.db'): group = 'build residue'
            elif path.startswith(('docs/','review/','P0-audit-20261202/')): group = 'records'
            elif p.suffix in ('.kt','.java','.cpp','.c','.h','.cs','.kts','.rs','.swift'): group = 'source'
            elif p.suffix in ('.tsv','.dict','.onnx','.gguf','.zip','.bin','.model'): group = 'data'
            elif path.startswith(('tools/','tests/','devtools/')): group = 'tool or test'
            else: group = 'other'
            counts[group]+=1
            w.writerow([path,mode,oid,size,hashes[oid],group])
            if group=='build residue': print(path)
    print(len(rows),dict(counts),'repeated objects',sum(n>1 for n in hashes.values()))
if __name__=='__main__':
    main(pathlib.Path(sys.argv[1]))
