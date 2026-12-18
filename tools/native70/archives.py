"""Fetch commit-specific upstream snapshots for offline review, without Git history."""
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import hashlib, os, json, re, subprocess, sys, tarfile


def fetch(item):
    repo = item['url'].removeprefix('https://github.com/').removesuffix('.git')
    sha = item['commit']
    if not re.fullmatch(r'[\w.-]+/[\w.-]+', repo) or not re.fullmatch('[0-9a-f]{40}',sha):
        raise ValueError(repo)
    url = f'https://codeload.github.com/{repo}/tar.gz/{sha}'
    archive = dest / (repo.replace('/', '-') + '-' + sha + '.tar.gz')
    part = archive.with_suffix(f'.{os.getpid()}.part')
    try:
        if not archive.exists():
            subprocess.run(['curl','-fsS','--max-time','1200','--retry','2',url,'-o',str(part)],check=True)
        path = archive if archive.exists() else part
        with tarfile.open(path,'r|gz') as t:
            if t.pax_headers.get('comment') != sha:
                raise ValueError('Unexpected upstream archive revision: '+repo)
            count = sum(1 for f in t if f.isfile())
        if not count:
            raise ValueError('Empty archive: '+repo)
        with path.open('rb') as s:
            checksum = hashlib.file_digest(s, "sha256").hexdigest()
        if path == part:
            part.rename(archive)
        print(repo, count, flush=True)
        return dict(item,archive=archive.name,sha256=checksum,files=count)
    finally:
        part.unlink(missing_ok=True)

if __name__ == '__main__':
    dest = Path(sys.argv[1]).resolve()
    dest.mkdir(exist_ok=True, parents=True)
    items = json.loads(Path(__file__).with_name('lock.json').read_text(encoding='utf8'))['modules']
    with ThreadPoolExecutor(4) as pool:
        manifest = list(pool.map(fetch,items))
    expected=json.loads(Path(__file__).with_name('archives.json').read_text(encoding='utf8'))
    if manifest != expected:
        raise ValueError('Upstream archive does not match locked revision and checksum')
    (dest/'archives.json').write_text(json.dumps(manifest,indent=2)+'\n',encoding='utf8')
