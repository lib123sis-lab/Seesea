#!/usr/bin/env python3
"""Publishable ZIPs from existing stock terms, never a user's private files."""
import argparse
import hashlib
import json
from pathlib import Path
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED
from prepare_optional_stock import ASSETS, ROOT

def package(prepared, output):
    reports=json.loads((prepared/'report.json').read_text(encoding='utf-8'))
    verification=json.loads((prepared/'verification.json').read_text(encoding='utf-8'))
    assert len(verification['combinations'])==7 and all(not item['regressions'] for item in verification['combinations'])
    result=[];output.mkdir(parents=True,exist_ok=True)
    for item in reports:
        identifier=item['id'];name={'music-cn':'music','professional-cn':'professional','hotwords-cn':'hotwords'}[identifier]
        binary=(prepared/(identifier+'.dict')).read_bytes()
        source=(prepared/(identifier+'.txt')).read_bytes()
        assert verification['roundtripEntries'][identifier]==item['entries']
        files={identifier+'.dict':binary, 'source/'+identifier+'.txt':source,
               'source/'+item['source']:(ASSETS/'dictionaries'/item['source']).read_bytes(),
               'LICENSE-GPL-3.0.txt':(ASSETS/'dictionaries/LICENSE-GPL-3.0.txt').read_bytes(),
               'SOURCES.md':(ASSETS/'dictionaries/SOURCES.md').read_bytes(),
               'verification.json':(prepared/'verification.json').read_bytes()}
        if identifier=='music-cn':
            files['source/MUSIC_SOURCE.md']=(ROOT/'data/music/v054/README.md').read_bytes()
        note=(f"# {item['name']}\n\n{item['entries']}个原生词语—拼音组合，沿用工程现有词表和注音，不称本轮逐词重新审核。"
              "补充包采用原有0分值，不改基础模型。七种启用组合与仅基础中文对照，197日常样本均无名次退化；主机结果不是设备验收。\n"
              "不默认安装，不随APK内置；下载后导入，停用或删除不会删除个人学习。原始词表、对应原生输入及项目既有GPL-3.0词库许可随包。"
              "音乐的MusicBrainz核心事实元数据原始许可为CC0，未复制歌词或音频。公共专业表是预先整理的话题词表，不含用户词典或学习记录。\n"
              "热词当前仍为2022—2026精选56条，近百年扩展未完成；不可宣称完整百年热词。\n"
              "各包保留独立使用所需词条，跨包重叠不通过丢词来消除；最终跨全部词库的原生去重仍另行验收。\n"
              f"使用libime 1.1.12的libime_pinyindict source/{identifier}.txt {identifier}.dict可重建。\n")
        files['README.md']=note.encode('utf-8')
        archive_path=output/(name+'-v1.zip')
        with ZipFile(archive_path,'w',ZIP_DEFLATED,compresslevel=6) as archive:
            for filename,content in files.items():
                info=ZipInfo(filename,date_time=(2026,10,23,0,0,0));info.compress_type=ZIP_DEFLATED
                info.external_attr=0o100644<<16;archive.writestr(info,content)
        result.append({**item,'filename':archive_path.name,'bytes':archive_path.stat().st_size,
                       'sha256':hashlib.sha256(archive_path.read_bytes()).hexdigest(),
                       'license':'GPL-3.0 project lexicon; MusicBrainz core facts CC0 where applicable'})
    return result

if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--prepared',type=Path,required=True);parser.add_argument('--output',type=Path,required=True)
    args=parser.parse_args()
    print(json.dumps(package(args.prepared,args.output),ensure_ascii=False,indent=2))
