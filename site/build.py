from pathlib import Path
import json, os, re, urllib.request, html, shutil

root = Path(__file__).resolve().parent
out = Path(os.getenv('SITE_OUT', '_site'))
out.mkdir(exist_ok=True)
for file in ['Seesea-0.70.mp4','film-poster.jpg','style.css','verify.js','download-sw.js']:
    shutil.copyfile(root/file,out/file)
shutil.copyfile(root.parent/'app/src/main/res/mipmap-xxxhdpi/ic_seesea.png',out/'icon.png')

def release(repo, tag=None):
    url = 'https://api.github.com/repos/lib123sis-lab/'+repo+'/releases/'+('tags/'+tag if tag else 'latest')
    headers = {'User-Agent':'Seesea-pages'}
    if os.getenv('GH_TOKEN'):
        headers['Authorization'] = 'Bearer '+os.environ['GH_TOKEN']
    with urllib.request.urlopen(urllib.request.Request(url,headers=headers),timeout=30) as response:
        data = json.load(response)
    assert re.fullmatch(r'v[0-9.]+', data['tag_name'])
    if tag:
        assert data['tag_name'] == tag and not data['draft'] and not data['prerelease']
    return data

# /latest is reserved for users running the legacy 0.70 updater.
android = release('Seesea', 'v0.72')
shared = release('Seesea', 'v0.70')  # unchanged JNI sources and JVM library
bridge = release('Seesea', 'v0.71')
windows = release('penguin-clipboard-sync')
values = {'version':android['tag_name'], 'winver':windows['tag_name']}
files = {}
parts = json.loads((root/'parts.json').read_text(encoding='utf8'))
parallel = {}
hosts = ['edgeone.gh-proxy.org', 'gh.monlor.com', 'cdn.gh-proxy.org', 'hub.ddayh.com', 'gh-proxy.org']
for key, data, suffix in [('apk',android,'-arm64-v8a.apk'),('exe',windows,'Seesea-Windows-x64.exe'),
                          ('src',android,'-source.zip'),('bridge',bridge,'-arm64-v8a.apk'),('deps',shared,'-upstream.zip'),('jar',shared,'.jar')]:
    matches = [a for a in data['assets'] if a['name'].endswith(suffix)]
    if len(matches)!=1:
        raise ValueError('Missing or ambiguous release asset: '+key)
    asset = matches[0]
    digest = asset['digest'].removeprefix('sha256:')
    url = asset['browser_download_url']
    assert re.fullmatch('[a-f0-9]{64}',digest) and asset['size']>0
    assert re.fullmatch(r'https://github.com/lib123sis-lab/(Seesea|penguin-clipboard-sync)/releases/download/v[0-9.]+/[A-Za-z0-9._-]+',url)
    size = asset['size']
    files[key] = dict(url=url,sha256=digest,size=size)
    values[key] = url
    values[key+'size'] = f'{size/1e6:.1f} MB' if size>=1e6 else f'{size/1000:.1f} KB'
    values[key+'links'] = f'''<details><summary>备用下载与校验</summary><p>第三方代理，下载后请核对 SHA-256。</p>
    <div class="routes"><a href="https://gh-proxy.org/{url}">gh-proxy.org ↗</a><a href="https://gh-proxy.com/{url}">gh-proxy.com ↗</a></div>
    <code>{digest}</code><button data-copy="{digest}">复制 SHA-256</button></details>'''
    if key in ('apk', 'bridge'):
        options = ''.join(f'<a href="https://{host}/{url}">{host} ↗</a>' for host in hosts)
        values[key+'links'] = f'''<div class="speed"><p>备用线路 · 第三方代理</p><div class="mirrors">{options}<a href="{url}">GitHub 原站 ↗</a></div></div>
        <details><summary>校验 SHA-256</summary><code>{digest}</code><button data-copy="{digest}">复制 SHA-256</button></details>'''
        if digest in parts:
            data = parts[digest]
            assert len(data['hashes']) == (size + data['chunk'] - 1) // data['chunk']
            parallel[asset['name']] = dict(**data, size=size, url=url, mirrors=['https://'+h+'/' for h in hosts])
(out/'parallel.json').write_text(json.dumps(parallel),encoding='utf8')
page = re.sub(r'@@(\w+)@@',lambda m:values[m[1]],(root/'index.html').read_text(encoding='utf8'))
(out/'index.html').write_text(page,encoding='utf8')
(out/'downloads.json').write_text(json.dumps(files,indent=2))
(out/'SHA256SUMS.txt').write_text(''.join(f"{x['sha256']}  {x['url'].split('/')[-1]}\n" for x in files.values()))
