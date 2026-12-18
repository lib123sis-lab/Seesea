"""Local preflight. Only report counts and object IDs, never matched data."""
import collections, json, re, subprocess
from pathlib import Path

ROOT=Path(__file__).resolve().parents[2]
def git(*args):
    return subprocess.check_output(['git', *args],cwd=ROOT)

def scan():
    suspicious = re.compile(rb'(?i)(?:^|/)(?:\.env(?:\..*)?|local\.properties|id_rsa|.*\.(?:p12|pfx|dpapi|keystore|jks|pem|key)|local-support/.*)$')
    tokens = re.compile(rb'-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----|gh[pousr]_[A-Za-z0-9]{34,}|sk-(?:proj-)?[A-Za-z0-9_-]{42,}|AKIA[0-9A-Z]{16}')
    objects = git('rev-list','--objects','--all').splitlines()
    paths = {line.split(b' ',1)[0]:line.split(b' ',1)[1] for line in objects if b' ' in line}
    sizes = subprocess.run(['git','cat-file','--batch-check=%(objectname) %(objecttype) %(objectsize)'],input=b'\n'.join(paths)+b'\n',cwd=ROOT,stdout=subprocess.PIPE,check=True)
    flags = collections.defaultdict(list)
    count = 0
    with subprocess.Popen(['git','cat-file','--batch'],cwd=ROOT,stdin=subprocess.PIPE,stdout=subprocess.PIPE) as cat:
        for line in sizes.stdout.splitlines():
            key,kind,size = line.split()
            if kind != b'blob':
                continue
            if suspicious.search(paths[key]):
                flags['path'].append(key.decode())
            cat.stdin.write(key+b'\n')
            cat.stdin.flush()
            header=cat.stdout.readline().split()
            if header != [key,kind,size]:
                raise ValueError('Invalid git object header')
            remaining=int(size)
            tail=b''
            matched=False
            while remaining:
                buf=cat.stdout.read(min(remaining,1048576))
                if not buf:
                    raise EOFError()
                if not matched and tokens.search(tail+buf):
                    flags['pattern'].append(key.decode())
                    matched=True
                tail=buf[-128:]
                remaining-=len(buf)
            if cat.stdout.read(1)!=b'\n':
                raise ValueError('Invalid batch separator')
            count+=1
        cat.stdin.close()
        if cat.wait():
            raise RuntimeError('git cat-file failed')
    print(json.dumps(dict(blobs=count,findings=dict(flags))))
    return bool(flags)
if __name__=='__main__':
    raise SystemExit(int(scan()))

