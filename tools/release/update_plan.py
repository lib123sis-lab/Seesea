"""Build small, deterministic copy/literal patches. Publish only after external signing."""
import argparse, gzip, hashlib, json, struct, sys, zipfile
from pathlib import Path

BLOCK = 1 << 20

def index(path):
    chunks, h = [], hashlib.sha256()
    with path.open('rb') as fp:
        while data := fp.read(BLOCK):
            h.update(data)
            chunks.append(hashlib.sha256(data).hexdigest())
    return dict(size=path.stat().st_size, sha=h.hexdigest(), hashes=chunks)

def offset(fp, entry):
    fp.seek(entry.header_offset+26)
    return entry.header_offset+30+sum(struct.unpack('<HH', fp.read(4)))

def write_patch(base, target, output):
    records, pos = [], 0
    with zipfile.ZipFile(base) as old, zipfile.ZipFile(target) as new, base.open('rb') as a, target.open('rb') as b:
        for entry in sorted(new.infolist(), key=lambda x:x.header_offset):
            prev = old.NameToInfo.get(entry.filename)
            size = entry.compress_size
            if not prev or size < 512 or (size, entry.CRC) != (prev.compress_size, prev.CRC):
                continue
            start, end = offset(a, prev), offset(b, entry)
            if end < pos:
                raise ValueError('overlap')
            # offset() reads the local header. Compare payloads after names and alignment padding.
            a.seek(start)
            b.seek(end)
            left = size
            while left:
                n = min(BLOCK, left)
                if a.read(n) != b.read(n):
                    break
                left -= n
            if left:
                continue
            records.append((pos, end-pos, start, size))
            pos = end+size
        records.append((pos, target.stat().st_size-pos, 0, 0))
        with output.open('wb') as raw, gzip.GzipFile(filename='',fileobj=raw, mode='wb',mtime=0,compresslevel=6) as out:
            out.write(struct.pack('>4sI',b'SSD1',len(records)))
            for pos,length,start,size in records:
                out.write(struct.pack('>IQI',length,start,size))
                b.seek(pos)
                while length:
                    data = b.read(min(BLOCK,length))
                    if not data: raise EOFError()
                    out.write(data)
                    length -= len(data)

def verify_patch(base, patch, target_size, target_sha):
    """Stream the same SSD1 reconstruction as the phone, without a second full APK on disk."""
    digest = hashlib.sha256()
    remaining = target_size
    base_size = base.stat().st_size

    def consume(stream, length):
        while length:
            block = stream.read(min(length, BLOCK))
            if not block:
                raise ValueError("Truncated update")
            digest.update(block)
            length -= len(block)

    with base.open('rb') as old, gzip.open(patch, 'rb') as source:
        magic, count = struct.unpack('>4si', source.read(8))
        if magic != b'SSD1' or not 1 <= count <= 100000:
            raise ValueError("Invalid update header")
        for _ in range(count):
            literal, start, size = struct.unpack('>iqi', source.read(16))
            remaining -= literal + size
            if min(start, size, literal, remaining) < 0 or start + size > base_size:
                raise ValueError("Invalid update range")
            consume(source, literal)
            old.seek(start)
            consume(old, size)
        if remaining or source.read(1) or digest.hexdigest() != target_sha:
            raise ValueError("Update does not reconstruct the signed target")


# Stay readable by older clients with a 256 KiB signed metadata cap.
def encode_plan(info):
    return json.dumps(info, ensure_ascii=True, separators=(',', ':')).encode()


def fits_plan(info, delta):
    previous = info['deltas']
    return len(previous) < 8 and len(encode_plan(dict(info, deltas=previous + [delta]))) <= 255000


def build(target, bases, folder, routes):
    folder.mkdir(exist_ok=True, parents=True)
    info = index(target)
    digest = info.pop('sha')
    info.update(target=digest, routes=routes, deltas=[])
    if len(routes) > 12 or len(encode_plan(info)) > 255000:
        raise ValueError('Full update metadata exceeds client limits')
    seen = {digest}
    for base in bases:
        old = index(base)
        if old['sha'] in seen: continue
        seen.add(old['sha'])
        patch = folder/(old['sha']+'.tmp')
        write_patch(base,target,patch)
        data = index(patch)
        if data['size'] >= info['size'] * 0.8:
            patch.unlink()
            continue
        verify_patch(base, patch, info['size'], digest)
        data.update(base=old['sha'],baseSize=old['size'])
        if not fits_plan(info, data):
            patch.unlink()
            print("Full package only for", old['sha'], "(legacy plan limit)", file=sys.stderr)
            continue
        patch.replace(folder/('Seesea-'+data['base']+'-'+data['sha']+'.delta'))
        info['deltas'].append(data)
    payload = encode_plan(info)
    (folder/(digest+'.json')).write_bytes(payload)
    print(digest)

if __name__ == '__main__':
    cli=argparse.ArgumentParser()
    cli.add_argument('target',type=Path)
    cli.add_argument('folder',type=Path)
    cli.add_argument('base',type=Path,nargs='*')
    cli.add_argument('--route',action='append',default=[])
    args=cli.parse_args()
    build(args.target,args.base,args.folder,args.route)
