#!/usr/bin/env python3
"""Build the ASR hotword pronunciation table with pypinyin."""
import hashlib,json
from pathlib import Path
from pypinyin import pinyin,Style
from pypinyin.constants import PINYIN_DICT
ROOT=Path(__file__).resolve().parents[2]
DATA=ROOT/'data/voice/v2'; OUT=ROOT/'app/src/main/assets/voice'
OUT.mkdir(parents=True,exist_ok=True)
pronunciations={chr(code):sorted({r[0] for r in pinyin(chr(code),style=Style.NORMAL,heteronym=True) if r[0].isascii() and r[0].isalpha()}) for code in PINYIN_DICT if 0x4e00<=code<=0x9fff}
(OUT/'pronunciations-v2.json').write_text(json.dumps(pronunciations,ensure_ascii=False,separators=(',',':')))
manifest=json.loads((DATA/'manifest.json').read_text());manifest['generated']={'pronunciation_characters':len(pronunciations),'files':{f.name:{'bytes':f.stat().st_size,'sha256':hashlib.sha256(f.read_bytes()).hexdigest()} for f in [OUT/'pronunciations-v2.json']}}
(DATA/'manifest.json').write_text(json.dumps(manifest,ensure_ascii=False,indent=2)+'\n')
print(json.dumps(manifest['generated'],ensure_ascii=False))
