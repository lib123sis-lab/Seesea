#!/usr/bin/env python3
"""Inspect packaged theme, deleted class descriptors and parse-sensitive resources.
This does not install or run the APK.
"""
import argparse,zipfile,struct,hashlib,json,io
from pathlib import Path
from PIL import Image
p=argparse.ArgumentParser();p.add_argument('apk',type=Path);p.add_argument('--evidence',type=Path,required=True);a=p.parse_args();r=Path(__file__).resolve().parents[2]
with zipfile.ZipFile(a.apk)as z:
 assert z.testzip()is None
 info=z.getinfo('resources.arsc');assert info.compress_type==zipfile.ZIP_STORED
 with a.apk.open('rb')as f:
  f.seek(info.header_offset);header=f.read(30);name,extra=struct.unpack('<HH',header[26:30]);offset=info.header_offset+30+name+extra
 assert offset%4==0
 assets={}
 for name,dimensions in [('portrait.png',(96,128)),('sway.png',(2112,128))]:
  member='assets/theme/adelie/'+name;b=z.read(member);assert b==(r/'app/src/main'/member).read_bytes()
  assert Image.open(io.BytesIO(b)).size==dimensions
  assets[name]={'bytes':len(b),'sha256':hashlib.sha256(b).hexdigest()}
 originals=json.loads((r/'theme-assets/sources.json').read_text())['originals']
 assert not any(i['name'] in name for i in originals for name in z.namelist())
 dex=[z.read(n)for n in z.namelist()if n.endswith('.dex')]
 removed=['TextEditingWindow','TextEditingUi','TextEditingButton']
 for name in removed:
  descriptor=('Lorg/fcitx/fcitx5/android/input/editing/'+name+';').encode()
  assert not any(descriptor in b for b in dex),name
 assert any(b'Lorg/fcitx/fcitx5/android/data/theme/PenguinAvatarView;'in b for b in dex)
 assert any(b'Lorg/fcitx/fcitx5/android/data/theme/Theme$Runtime;'in b for b in dex)
result={'apk_zip_crc':'passed','resources_arsc':'stored','resources_data_offset':offset,'resources_four_byte_aligned':True,'theme_assets':assets,'large_original_images_packaged':False,'removed_dedicated_editor_classes_absent':removed,'penguin_avatar_and_runtime_classes_present':True,'install_or_device_execution':False}
a.evidence.mkdir(parents=True,exist_ok=True);(a.evidence/'theme-apk-audit.json').write_text(json.dumps(result,indent=2));print(json.dumps(result))
