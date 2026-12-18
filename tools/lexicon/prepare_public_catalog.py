#!/usr/bin/env python3
"""Pin already published public archives for the Android cross-category manager."""
import argparse, hashlib, json
from pathlib import Path
from zipfile import ZipFile

def prepare(catalog, archives, wiki):
    resources=[]
    for source in catalog['resources']:
        item={key:source[key] for key in ('id','name','filename','bytes','sha256','url','license')}
        path=archives/item['filename']
        assert path.stat().st_size==item['bytes']
        assert hashlib.sha256(path.read_bytes()).hexdigest()==item['sha256']
        item['kind']='game' if item['id']=='games' else 'zip'
        item['dictionaries']=[]
        with ZipFile(path) as archive:
            for name in archive.namelist():
                if not name.endswith('.dict'):continue
                assert '/' not in name
                value=archive.read(name)
                item['dictionaries'].append({'id':name[:-5],'bytes':len(value),'sha256':hashlib.sha256(value).hexdigest()})
        assert item['dictionaries']
        resources.append(item)
    for source in wiki['resources']:
        item={key:source[key] for key in ('id','name','filename','bytes','sha256','url','license')}
        item['kind']='wiki';resources.append(item)
    assert len({item['id'] for item in resources})==len(resources)
    return {'version':1,'resources':resources,'excluded':'Core Chinese and user-owned files; Sogou requires user download/import.'}

if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--catalog',type=Path,required=True);parser.add_argument('--archives',type=Path,required=True)
    parser.add_argument('--wiki',type=Path,required=True);parser.add_argument('--out',type=Path,required=True)
    a=parser.parse_args()
    a.out.write_text(json.dumps(prepare(json.loads(a.catalog.read_text(encoding='utf-8')),a.archives,json.loads(a.wiki.read_text(encoding='utf-8'))),ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
