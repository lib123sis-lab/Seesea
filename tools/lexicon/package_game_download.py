#!/usr/bin/env python3
"""Assemble the current optional game ZIP with sources, licenses and known-old versions."""
import hashlib
import json
from pathlib import Path
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

ROOT = Path(__file__).resolve().parents[2]
DATA = ROOT/'data/lexicon/games'

def package():
    source = json.loads((DATA/'manifest.json').read_text(encoding='utf-8'))
    previous = []
    for path in sorted((DATA/'distribution').glob('legacy-v*/manifest.json')):
        previous.extend(json.loads(path.read_text(encoding='utf-8'))['packs'])
    entries = []
    for item, name in zip(source['packs'], ('洛克王国：世界', '战双帕弥什')):
        binary = (DATA/'distribution'/(item['id']+'.dict')).read_bytes()
        assert not binary.startswith(b'version https://git-lfs')
        entries.append({'id':item['id'], 'name':name, 'entries':item['entries'], 'bytes':len(binary),
                        'sha256':hashlib.sha256(binary).hexdigest(), 'defaultEnabled':False})
    unique_previous = {(item['id'],item['sha256']):item for item in previous}
    manifest = {'version':1, 'releaseVersion':5, 'nativeFormat':'libime Pinyin binary dictionary',
                'nativeEngineVersion':'1.1.12', 'buildEnvironment':'local verified WSL, not hosted CI',
                'sourceSha256':source['sourceSha256'], 'packs':entries,
                'previousPacks':[item for item in unique_previous.values()
                                 if any(new['id']==item['id'] and new['sha256']!=item['sha256'] for new in entries)],
                'bundleFilename':'unified-games-v4.zip',
                'downloadPage':'https://github.com/lib123sis-lab/penguin-lexicon-resources/releases/tag/lexicons-v3'}
    raw = (json.dumps(manifest,ensure_ascii=False,indent=2)+'\n').encode('utf-8')
    files = {item['id']+'.dict':(DATA/'distribution'/(item['id']+'.dict')).read_bytes() for item in entries}
    files.update({'manifest.json':raw, 'source/entries.tsv':(DATA/'entries.tsv').read_bytes(),
                  'source/sources.json':(DATA/'sources.json').read_bytes(),
                  'LICENSE-ROCO-CC-BY-SA-4.0.txt':(DATA/'licenses/ROCO-CC-BY-SA-4.0.txt').read_bytes(),
                  'LICENSE-PNS.txt':b'Original PNS selection: CC0-1.0. Expanded text terms: user-authorized distribution; source mapping retained locally at user request. No fabricated open-content license. No artwork, dialogue, recordings or private learning data.\n'})
    files['README.md'] = ('# 统一游戏词库 v4\n\n'
        '洛克王国：世界3758条；战双帕弥什3676条（均为维基类目与页面标题抽取并去重）。\n'
        '洛克来源为WIKI贡献者、JayeGT002固定镜像与wiki.biligame.com/nrc，已提取名称、增加普通话注音、去重和编译，'
        '派生词库按CC BY-SA 4.0分发，署名、源版本和改动说明见source/sources.json。'
        '不代表官方配音或最新游戏版本确认。战双原选择/注音按CC0-1.0，扩充条目按用户授权分发，详细来源映射仅本地保留。\n'
        '全拼可能需正确音节分界，如qi\'e；短简称候选较多，可展开候选或补全拼音。'
        '石石和未定读音名称未计入。未声称每个简称首选。\n'
        'ZIP带原生输入源和相应许可说明，需支持v3清单和已知旧版更新的应用版本；旧应用保留对应旧包。'
        '仅词库，不含APK、游戏美术或私人学习数据。\n').encode('utf-8')
    (ROOT/'app/src/main/assets/dictionaries/game-packs/manifest.json').write_bytes(raw)
    output = DATA/'distribution'/manifest['bundleFilename']
    with ZipFile(output,'w',ZIP_DEFLATED,compresslevel=6) as archive:
        for name,content in files.items():
            info=ZipInfo(name,date_time=(2026,10,23,0,0,0));info.compress_type=ZIP_DEFLATED
            info.external_attr=0o100644<<16;archive.writestr(info,content)
    return {'filename':output.name,'bytes':output.stat().st_size,
            'sha256':hashlib.sha256(output.read_bytes()).hexdigest(),'packs':entries}

if __name__ == '__main__':
    print(json.dumps(package(),ensure_ascii=False,indent=2))
