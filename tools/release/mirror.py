"""Sync verified release files to an explicitly enabled S3-compatible bucket."""
import hashlib, json, os, re, subprocess, tempfile, urllib.request
from pathlib import Path

def metadata(repo, tag):
    return json.loads(subprocess.check_output(['gh','api',f'repos/lib123sis-lab/{repo}/releases/{tag}']))

def select():
    stable=os.getenv('SEESEA_STABLE_TAG') or 'v0.72'
    tags=[stable,'v0.71','v0.70','v0.72']
    seen=set()
    sources=[]
    for t in dict.fromkeys(tags):
        if not re.fullmatch(r'v[0-9.]+(?:-[0-9]+)?', t): raise ValueError('Unexpected tag')
        sources.append(('Seesea','tags/'+t))
    sources.append(('penguin-clipboard-sync','latest'))
    for repo, tag in sources:
        for a in metadata(repo, tag)['assets']:
            n=a['name']
            if not re.fullmatch(r'[a-zA-Z0-9_.-]+',n): continue
            if tag=='tags/v0.70' and not n.endswith(('-upstream.zip','.jar')): continue
            if repo!='Seesea' and n!='Seesea-Windows-x64.exe': continue
            if not n.endswith(('.apk','.zip','.jar','.exe','.delta','.plan','.patch')): continue
            if a['state']!='uploaded' or not re.fullmatch('sha256:[0-9a-f]{64}',a['digest']): raise ValueError(n)
            if n in seen: continue
            seen.add(n)
            yield a

def main():
    import boto3
    endpoint=os.environ['S3_ENDPOINT']
    if not endpoint.startswith('https://'): raise ValueError('HTTPS endpoint required')
    s3=boto3.client('s3',endpoint_url=endpoint)
    bucket=os.environ['S3_BUCKET']
    for a in select():
        sha=a['digest'][7:]
        key='assets/'+a['name']
        try:
            old=s3.head_object(Bucket=bucket,Key=key)
            if old['ContentLength']==a['size'] and old['Metadata'].get('sha256')==sha: continue
        except s3.exceptions.ClientError as e:
            if e.response['ResponseMetadata']['HTTPStatusCode']!=404: raise
        with tempfile.TemporaryDirectory() as td:
            f=Path(td)/a['name']
            h=hashlib.sha256()
            with urllib.request.urlopen(a['browser_download_url'],timeout=90) as r, f.open('wb') as out:
                while data:=r.read(1048576):
                    out.write(data)
                    h.update(data)
            if f.stat().st_size!=a['size'] or h.hexdigest()!=sha: raise ValueError(f.name)
            s3.upload_file(str(f),bucket,key,ExtraArgs={'Metadata':{'sha256':sha},
                'ContentType':'application/octet-stream','CacheControl':'public,max-age=300,must-revalidate'})
            info=s3.head_object(Bucket=bucket,Key=key)
            assert info['ContentLength']==a['size'] and info['Metadata']['sha256']==sha
            print('verified',key)
if __name__=='__main__': main()
