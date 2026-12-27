from pathlib import Path
import hashlib, json, os, re, urllib.request, shutil, sys

from languages import catalog, render_pages

root = Path(__file__).resolve().parent
out = Path(os.getenv('SITE_OUT', '_site'))
out.mkdir(exist_ok=True)
for file in ['language.js','language.css','wechat.png','alipay.jpg','style.css','verify.js','download-sw.js']:
    shutil.copyfile(root/file,out/file)
shutil.copyfile(root.parent/'app/src/main/res/mipmap-xxxhdpi/ic_seesea.png',out/'icon.png')

def release(repo, tag=None):
    url = 'https://api.github.com/repos/lib123sis-lab/'+repo+'/releases/'+('tags/'+tag if tag else 'latest')
    headers = {'User-Agent':'Seesea-pages'}
    if os.getenv('GH_TOKEN'):
        headers['Authorization'] = 'Bearer '+os.environ['GH_TOKEN']
    with urllib.request.urlopen(urllib.request.Request(url,headers=headers),timeout=30) as response:
        data = json.load(response)
    assert re.fullmatch(r'v[0-9.]+(?:-[0-9]+)?', data['tag_name'])
    if tag:
        assert data['tag_name'] == tag and not data['draft'] and not data['prerelease']
    return data

# Latest tracks stable. Link the 0.71 migration release separately.
readme = (root.parent/'README.md').read_text(encoding='utf8')
origin = 'https://github.com/lib123sis-lab/'
def linked_tag(repo, ext):
    pattern = re.escape(origin + repo + '/releases/download/') + r'(v[\d.]+(?:-\d+)?)/[\w.-]+\.' + ext + r'\)'
    tags = set(re.findall(pattern, readme))
    if len(tags) != 1:
        raise ValueError('Expected one download tag in README: '+repo)
    return tags.pop()

stable = linked_tag('Seesea', 'apk')
if os.getenv('SEESEA_STABLE_TAG') and os.environ['SEESEA_STABLE_TAG'] != stable:
    raise ValueError('SEESEA_STABLE_TAG and README differ')
android = release('Seesea', stable)
if sum(a['name'].lower().endswith('.apk') for a in android['assets']) != 1:
    raise ValueError('Expected exactly one APK for '+stable)
shared = release('Seesea', 'v0.70')  # unchanged JNI sources and JVM library
bridge = release('Seesea', 'v0.71')
windows = release('penguin-clipboard-sync', linked_tag('penguin-clipboard-sync', 'exe'))
values = {'version':android['tag_name'], 'winver':windows['tag_name']}
translations = catalog(root)
context = {lang: values.copy() for lang in translations}
files = {}
parts = json.loads((root/'parts.json').read_text(encoding='utf8'))
parallel = {}
hosts = ['gh-proxy.org', 'cdn.gh-proxy.org', 'hub.ddayh.com', 'gh.monlor.com']
mirror = os.getenv('SEESEA_CDN', '').strip()
if mirror and not re.fullmatch(r'https://[a-z0-9.-]+/assets/', mirror):
    raise ValueError('Invalid mirror origin')
if (root/'updates').is_dir():
    shutil.copytree(root/'updates',out/'updates',dirs_exist_ok=True)
for key, data, suffix in [('apk',android,'-arm64-v8a.apk'),('exe',windows,'Seesea-Windows-x64.exe'),
                          ('src',android,'-source.zip'),('code',android,'-code.zip'),('bridge',bridge,'-arm64-v8a.apk'),('deps',shared,'-upstream.zip'),('jar',shared,'.jar')]:
    matches = [a for a in data['assets'] if a['name'].endswith(suffix)]
    if len(matches)!=1:
        raise ValueError('Missing or ambiguous release asset: '+key)
    asset = matches[0]
    digest = asset['digest'].removeprefix('sha256:')
    url = asset['browser_download_url']
    assert re.fullmatch('[a-f0-9]{64}',digest) and asset['size']>0
    assert re.fullmatch(r'https://github.com/lib123sis-lab/(Seesea|penguin-clipboard-sync)/releases/download/v[0-9.]+(?:-[0-9]+)?/[A-Za-z0-9._-]+',url)
    size = asset['size']
    if key in ('apk','exe'):
        if asset['state'] != 'uploaded' or f']({url})' not in readme or f'](https://{hosts[0]}/{url})' not in readme:
            raise ValueError('README links do not match release: '+key)
        if digest not in parts:
            raise ValueError('Missing parallel download hashes: '+key)
    if key == 'apk':
        plan = root/'updates'/(digest+'.plan')
        expected = 'sha256:'+hashlib.sha256(plan.read_bytes()).hexdigest()
        if not any(a['name']==plan.name and a['digest']==expected for a in android['assets']):
            raise ValueError('Update plan differs from GitHub')
    files[key] = dict(url=url,sha256=digest,size=size)
    for lang, strings in translations.items():
        labels = context[lang]
        labels[key] = url
        size_label = f'{size/1e6:.2f} MB' if size >= 1e6 else f'{size/1000:.1f} KB'
        units = f"{size:,} {strings['bytes']}"
        labels[key+'size'] = size_label + (f'（{units}）' if lang.startswith('zh') else f' ({units})')
        options = ''.join(f'<a href="https://{host}/{url}">{host} ↗</a>' for host in hosts)
        if mirror:
            title = strings['mirror']
            options = f'<a href="{mirror}{asset["name"]}">{title} ↗</a>' + options
        routes = strings['routes']
        direct = strings['direct']
        check = strings['check']
        copy = strings['copy']
        links = f'''<div class="speed"><p>{routes}</p><div class="mirrors">{options}<a href="{url}">{direct} ↗</a></div></div>
        <details><summary>{check}</summary><code>{digest}</code><button data-copy="{digest}">{copy}</button></details>'''
        if key not in ('apk', 'bridge', 'exe'):
            title = strings['others']
            links = f'<details><summary>{title}</summary>{links}</details>'
        labels[key+'links'] = links
    if digest in parts:
        data = parts[digest]
        if (data['chunk'] != 4194304 or len(data['hashes']) != (size + data['chunk'] - 1) // data['chunk']
                or not all(re.fullmatch('[a-f0-9]{64}', h) for h in data['hashes'])):
            raise ValueError('Invalid parallel download hashes: '+key)
        parallel[asset['name']] = dict(**data, size=size, url=url, mirrors=([mirror] if mirror else []) + ['https://'+h+'/' for h in hosts])
(out/'parallel.json').write_text(json.dumps(parallel),encoding='utf8')
render_pages(root, out, translations, context, files)
(out/'downloads.json').write_text(json.dumps(files,indent=2))
(out/'SHA256SUMS.txt').write_text(''.join(f"{x['sha256']}  {x['url'].split('/')[-1]}\n" for x in files.values()))

# Explicit release check. Ordinary Pages builds avoid depending on proxy uptime.
if '--check-routes' in sys.argv:
    from concurrent.futures import ThreadPoolExecutor

    def probe(pair):
        name, item = pair
        start = 0
        end = min(item['chunk'], item['size']) - 1
        for route in item['mirrors']:
            target = route + (name if route.endswith('/assets/') else item['url'])
            req = urllib.request.Request(target, headers={
                'User-Agent': 'Seesea-pages/1.0',
                'Range': f'bytes={start}-{end}', 'Origin': 'https://lib123sis-lab.github.io'})
            with urllib.request.urlopen(req, timeout=30) as res:
                exposed = res.headers.get('Access-Control-Expose-Headers', '').lower()
                if (res.status != 206 or res.headers.get('Content-Range') != f"bytes 0-{end}/{item['size']}"
                        or res.headers.get('Access-Control-Allow-Origin') not in ('*', 'https://lib123sis-lab.github.io')
                        or not {'*', 'content-range'}.intersection(h.strip() for h in exposed.split(','))
                        or hashlib.sha256(res.read(end+2)).hexdigest() != item['hashes'][0]):
                    raise ValueError('Range, CORS or first chunk mismatch: '+target)
                print('Verified first chunk:', route, name)

    with ThreadPoolExecutor(max_workers=2) as pool:
        list(pool.map(probe, [(n, v) for n, v in parallel.items()
                             if v['url'] in (files['apk']['url'], files['exe']['url'])]))
