#!/usr/bin/env python3
# SPDX-License-Identifier: LGPL-2.1-or-later
"""Verify the exact tested post-patch source trees; never downloads or modifies them."""
import argparse
import hashlib
import json
from pathlib import Path


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def verify(libime, addons, lexicon_dedup=False, shared_mixed=False, sentence_context=False, nine_key_preedit=False, no_learning_nine_key=False, reading_choices=False, recent_context=False, phrase_frequency=False, builtin_daily=False, filtered_symbols=False, nine_reading_tail=False):
    root=Path(__file__).resolve().parent
    count=0
    records=json.loads((root/'libime-nine-key-sources.json').read_text(encoding='utf-8'))
    if lexicon_dedup:
        extra=root.parent/'lexicon'
        metadata=json.loads((extra/'active-pack-exact-dedup.json').read_text(encoding='utf-8'))
        if sha(extra/metadata['patch'])!=metadata['patchSha256']:
            raise ValueError('lexicon patch hash mismatch')
        for change in metadata['files']:
            record=next(r for r in records if r['path']==change['path'])
            if record['postSha256']!=change['beforeSha256']:
                raise ValueError('lexicon patch source chain mismatch')
            record['postSha256']=change['afterSha256']
    if nine_key_preedit:
        preedit=json.loads((root/'libime-nine-key-preedit.json').read_text(encoding='utf-8'))
        if sha(root/preedit['patch'])!=preedit['patchSha256']:
            raise ValueError('nine-key preedit patch hash mismatch')
        for change in preedit['files']:
            record=next(r for r in records if r['path']==change['path'])
            if record['postSha256']!=change['beforeSha256']:
                raise ValueError('nine-key preedit patch source chain mismatch')
            record['postSha256']=change['afterSha256']
    if phrase_frequency:
        directory=root.parent/'ranking'
        frequency=json.loads((directory/'cold-start-frequency.json').read_text(encoding='utf-8'))
        if sha(directory/frequency['libimePatch'])!=frequency['libimePatchSha256']:
            raise ValueError('phrase frequency libime patch mismatch')
        c2=json.loads((root.parent/'c2/manifest.json').read_text(encoding='utf-8'))
        for change in frequency['libimeFiles']:
            record=next((r for r in records if r['path']==change['path']),None)
            if record is None:
                baseline=next(r for r in c2['files'] if r['path']==change['path'])
                if baseline['afterSha256']!=change['beforeSha256']:
                    raise ValueError('phrase frequency C2 header baseline mismatch')
                record={'path':change['path'],'postSha256':change['beforeSha256']};records.append(record)
            if record['postSha256']!=change['beforeSha256']:
                raise ValueError('phrase frequency libime source chain mismatch')
            record['postSha256']=change['afterSha256']
    if builtin_daily:
        directory=root.parent/'ranking'
        daily=json.loads((directory/'builtin-daily.json').read_text(encoding='utf-8'))
        if sha(directory/daily['patch'])!=daily['patchSha256']:
            raise ValueError('builtin daily patch mismatch')
        for change in daily['files']:
            record=next(r for r in records if r['path']==change['path'])
            if record['postSha256']!=change['beforeSha256']:
                raise ValueError('builtin daily source chain mismatch; phrase frequency required')
            record['postSha256']=change['afterSha256']
    if nine_reading_tail:
        tail=json.loads((root/'nine-reading-tail.json').read_text(encoding='utf-8'))
        if sha(root/tail['patch'])!=tail['patchSha256']:
            raise ValueError('nine reading tail patch mismatch')
        for change in tail['files']:
            record=next(r for r in records if r['path']==change['path'])
            if record['postSha256']!=change['beforeSha256']:
                raise ValueError('nine reading tail source chain mismatch')
            record['postSha256']=change['afterSha256']
    for record in records:
        path=libime/record['path']
        if sha(path)!=record['postSha256']:
            raise ValueError(f'libime source mismatch: {record["path"]}')
        count+=1
    metadata=json.loads((root/'fcitx5-chinese-addons-5.1.10-nine-key.json').read_text(encoding='utf-8'))
    if sha(root/metadata['patch'])!=metadata['patchSha256']:
        raise ValueError('addon patch hash mismatch')
    if sha(root/'libime-nine-key.patch')!='157906167b1843db2e60839b81757d591893539b956c8f12291fbe246f691b93':
        raise ValueError('libime patch hash mismatch')
    if shared_mixed:
        extra=root.parent/'mixed'
        mixed=json.loads((extra/'shared-mixed.json').read_text(encoding='utf-8'))
        if sha(extra/mixed['patch'])!=mixed['patchSha256']:
            raise ValueError('mixed input patch hash mismatch')
        for change in mixed['files']:
            record=next(r for r in metadata['files'] if r['path']==change['path'])
            if record['afterSha256']!=change['beforeSha256']:
                raise ValueError('mixed input patch source chain mismatch')
            record['afterSha256']=change['afterSha256']
    if sentence_context:
        extra=root.parent/'correction'
        correction=json.loads((extra/'sentence-context.json').read_text(encoding='utf-8'))
        if sha(extra/correction['patch'])!=correction['patchSha256']:
            raise ValueError('sentence context patch hash mismatch')
        for change in correction['files']:
            record=next(r for r in metadata['files'] if r['path']==change['path'])
            if record['afterSha256']!=change['beforeSha256']:
                raise ValueError('sentence context source chain mismatch; shared mixed patch required')
            record['afterSha256']=change['afterSha256']
    if no_learning_nine_key:
        extra=json.loads((root/'no-learning-nine-key.json').read_text(encoding='utf-8'))
        if sha(root/extra['patch'])!=extra['patchSha256']:
            raise ValueError('no-learning nine-key patch hash mismatch')
        for change in extra['files']:
            record=next(r for r in metadata['files'] if r['path']==change['path'])
            if record['afterSha256']!=change['beforeSha256']:
                raise ValueError('no-learning nine-key source chain mismatch')
            record['afterSha256']=change['afterSha256']
    if reading_choices:
        extra=json.loads((root/'nine-key-reading-choices.json').read_text(encoding='utf-8'))
        if sha(root/extra['patch'])!=extra['patchSha256']:
            raise ValueError('reading choices patch hash mismatch')
        for change in extra['files']:
            record=next(r for r in metadata['files'] if r['path']==change['path'])
            if record['afterSha256']!=change['beforeSha256']:
                raise ValueError('reading choices source chain mismatch')
            record['afterSha256']=change['afterSha256']
    if recent_context:
        extra_dir=root.parent/'ranking'
        extra=json.loads((extra_dir/'recent-context.json').read_text(encoding='utf-8'))
        if sha(extra_dir/extra['patch'])!=extra['patchSha256']:
            raise ValueError('recent context patch hash mismatch')
        for change in extra['files']:
            record=next(r for r in metadata['files'] if r['path']==change['path'])
            if record['afterSha256']!=change['beforeSha256']:
                raise ValueError('recent context source chain mismatch')
            record['afterSha256']=change['afterSha256']
    if phrase_frequency:
        directory=root.parent/'ranking'
        if sha(directory/frequency['addonPatch'])!=frequency['addonPatchSha256']:
            raise ValueError('phrase frequency addon patch mismatch')
        for change in frequency['addonFiles']:
            record=next(r for r in metadata['files'] if r['path']==change['path'])
            if record['afterSha256']!=change['beforeSha256']:
                raise ValueError('phrase frequency addon source chain mismatch')
            record['afterSha256']=change['afterSha256']
    if filtered_symbols:
        directory=root.parent/'ranking'
        symbols=json.loads((directory/'filtered-symbols.json').read_text(encoding='utf-8'))
        if sha(directory/symbols['patch'])!=symbols['patchSha256']:
            raise ValueError('filtered symbols patch mismatch')
        for change in symbols['files']:
            record=next(r for r in metadata['files'] if r['path']==change['path'])
            if record['afterSha256']!=change['beforeSha256']:
                raise ValueError('filtered symbols source chain mismatch')
            record['afterSha256']=change['afterSha256']
    for record in metadata['files']:
        if sha(addons/record['path'])!=record['afterSha256']:
            raise ValueError(f'addon source mismatch: {record["path"]}')
        count+=1
    print(f'PASS {count} exact native post-patch source hashes and selected patch hashes; not a build or runtime test')


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--libime',required=True,type=Path)
    parser.add_argument('--addons',required=True,type=Path)
    parser.add_argument('--lexicon-dedup',action='store_true',help='Verify the additional active-pack match patch')
    parser.add_argument('--shared-mixed',action='store_true',help='Verify the shared nine-key/full-pinyin mixed input patch')
    parser.add_argument('--sentence-context',action='store_true',help='Verify the read-only C3 sentence context query patch')
    parser.add_argument("--nine-key-preedit",action="store_true")
    parser.add_argument("--no-learning-nine-key",action="store_true")
    parser.add_argument("--reading-choices",action="store_true")
    parser.add_argument("--recent-context",action="store_true")
    parser.add_argument("--phrase-frequency",action="store_true")
    parser.add_argument("--builtin-daily",action="store_true")
    parser.add_argument("--filtered-symbols",action="store_true")
    parser.add_argument("--nine-reading-tail",action="store_true")
    args=parser.parse_args()
    verify(args.libime,args.addons,args.lexicon_dedup,args.shared_mixed,args.sentence_context,args.nine_key_preedit,args.no_learning_nine_key,args.reading_choices,args.recent_context,args.phrase_frequency,args.builtin_daily,args.filtered_symbols,args.nine_reading_tail)
