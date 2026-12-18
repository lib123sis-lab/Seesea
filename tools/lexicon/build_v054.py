#!/usr/bin/env python3
"""Derive neutral native pinyin source and voice candidates from attested metadata.
Dependencies: pypinyin==0.55.0; opencc-python-reimplemented==0.1.7.
Use --checkpoint during collection; --install only when the snapshot is final.
"""
import argparse,collections,hashlib,json,pathlib,re
from functools import lru_cache
from opencc import OpenCC
from pypinyin import lazy_pinyin,Style
ROOT=pathlib.Path(__file__).resolve().parents[2]
ASSETS=ROOT/'app/src/main/assets'
CC=OpenCC('t2s')
OVERRIDES={'重庆':"chong'qing",'重庆东站':"chong'qing'dong'zhan",'重庆北站':"chong'qing'bei'zhan",'重庆西站':"chong'qing'xi'zhan",'长沙南站':"chang'sha'nan'zhan",'长江索道':"chang'jiang'suo'dao",'单向度的人':"dan'xiang'du'de'ren",'般若':"bo're",'般若波罗蜜多':"bo're'bo'luo'mi'duo",'吕梁':"lv'liang",'陈粒':"chen'li",'一人分饰两角':"yi'ren'fen'shi'liang'jue"}
def spelling(word):
 if word in OVERRIDES:return OVERRIDES[word]
 syllables=lazy_pinyin(word,style=Style.NORMAL,errors=lambda text:[text])
 if len(syllables)!=len(word) or any(not re.fullmatch('[a-zü]+',s) for s in syllables):raise ValueError(word)
 return "'".join(s.replace('ü','v') for s in syllables)
def music_words(rows):
 words={}
 for row in rows:
  for original in [row['title']]+[a['name'] for a in row['artists']]+[r['title'] for r in row.get('releases',[])]+[alias['name'] for a in row['artists'] for alias in a.get('aliases',[])]:
   word=CC.convert(original).strip()
   if 2<=len(word)<=40 and all('\u4e00'<=c<='\u9fff' for c in word):
    words.setdefault(word,row['id'])
 return words

@lru_cache(maxsize=1)
def baseline_pairs():
 pairs=set()
 for path in [pathlib.Path('/tmp/fcitx-sc-v054.txt'),pathlib.Path('/tmp/fcitx-modern-v054.txt')]:
  if path.exists():
   for line in path.read_text().splitlines():
    fields=line.rsplit(maxsplit=2)
    if len(fields)==3:pairs.add((fields[0],fields[1]))
 return pairs

def tsv(path):
 return [line.split('\t') for line in path.read_text().splitlines()[1:] if line.strip()]
def write(path,text):
 path.parent.mkdir(parents=True,exist_ok=True);temp=path.with_suffix(path.suffix+'.tmp');temp.write_text(text,encoding='utf8');temp.replace(path)
def build(install=False,sourcepath=None):
 data=ROOT/'data/music/v054';source=pathlib.Path(sourcepath) if sourcepath else data/'recordings.json';rows=json.loads(source.read_text()) if source.exists() else []
 music=music_words(rows);personal={r[0]:(r[1],r[2]) for r in tsv(ASSETS/'dictionaries/personal-vocabulary.tsv')}
 daily={r[0]:(r[1],r[2]) for r in tsv(ASSETS/'dictionaries/daily-vocabulary.tsv')}
 additions=json.loads((ROOT/'tools/lexicon/v054-additions.json').read_text());excluded=[]
 for category,words in additions.items():
  target=daily if category=="日常交流补充" else personal
  for word in words.split():
   if word not in target:
    try:target[word]=(spelling(word),category)
    except ValueError:excluded.append(word)
 music_rows=[]
 for word,mbid in sorted(music.items()):
  try:music_rows.append((word,spelling(word),'经典音乐民谣与独立音乐',mbid))
  except ValueError:excluded.append(word)
 music_tsv='词语\t拼音\t类别\tMusicBrainz录音ID\n'+''.join('\t'.join(row)+'\n' for row in music_rows)
 write(data/'music-vocabulary.tsv',music_tsv)
 combined={(w,p) for w,(p,_) in personal.items()}|{(w,p) for w,p,_,_ in music_rows}
 baseline=baseline_pairs()
 excluded_baseline=combined & (baseline | {(w,p) for w,(p,_) in daily.items()})
 native_pairs=combined - excluded_baseline
 native=''.join(f'{word} {pinyin} 0\n' for word,pinyin in sorted(native_pairs))
 write(data/'excluded-baseline-pairs.tsv',''.join(f'{w}\t{p}\n' for w,p in sorted(excluded_baseline)))
 daily_native=''.join(f'{w} {p} 0\n' for w,(p,_) in sorted(daily.items()))
 write(data/'daily-cn-v054.txt',daily_native)
 write(data/'personal-cn-v054.txt',native)
 # Daily has its own native dictionary; never remove the existing daily pack.
 candidates={}
 for word,(_,category) in personal.items():
  if 4<=len(word)<=24 and all('\u4e00'<=c<='\u9fff' for c in word) and category not in ('出行与日常','数码与隐私'):
   candidates.setdefault(word,'personal:'+word)
 for word,_,_,mbid in music_rows:
  if 4<=len(word)<=24:candidates.setdefault(word,'musicbrainz:'+mbid)
 voice={'version':'0.5.4','source':'curated personal names/terms; MusicBrainz CC0 factual titles and artist names; data/music/v054/README.md','license':'CC0 MusicBrainz core metadata; original factual curated vocabulary','kind':'vocabulary','entries':[{'id':'vocabulary:'+identifier+':'+hashlib.sha256(word.encode('utf8')).hexdigest()[:12],'text':word} for word,identifier in sorted(candidates.items())]}
 write(data/'vocabulary-v054.json',json.dumps(voice,ensure_ascii=False,separators=(',',':'))+'\n')
 manifest={'version':'0.5.4','source':'https://musicbrainz.eu/ws/2/','license':'CC0 core metadata only','selection':'curated fixed artist catalogue; round-robin recording pages; first release 1980–2026','recording_mbids':len(rows),'unique_music_spellings':len(music_rows),'personal_nonmusic_words':len(personal),'personal_native_unique_pairs':len(native_pairs),'excluded_native_baseline_pairs':len(excluded_baseline),'daily_total':len(daily),'daily_net_additions':len(daily)-388,'personal_net_additions':len(personal)-416,'voice_candidates':len(candidates),'native_weight':0,'excluded_unspellable':excluded,'files':{p.name:{'bytes':p.stat().st_size,'sha256':hashlib.sha256(p.read_bytes()).hexdigest()} for p in [source,data/'music-vocabulary.tsv',data/'personal-cn-v054.txt',data/'vocabulary-v054.json'] if p.exists()}}
 write(data/'manifest.json',json.dumps(manifest,ensure_ascii=False,indent=2)+'\n')
 if install:
  write(ASSETS/'dictionaries/daily-vocabulary.tsv','词语\t拼音\t类别\n'+''.join(f'{word}\t{pinyin}\t{category}\n' for word,(pinyin,category) in daily.items()))
  write(ASSETS/'dictionaries/personal-vocabulary.tsv','词语\t拼音\t类别\n'+''.join(f'{word}\t{pinyin}\t{category}\n' for word,(pinyin,category) in personal.items()))
  write(ASSETS/'dictionaries/music-vocabulary.tsv',music_tsv)
  write(ASSETS/'voice/vocabulary-v054.json',json.dumps(voice,ensure_ascii=False,separators=(',',':'))+'\n')
 print(json.dumps({k:v for k,v in manifest.items() if k!='files'},ensure_ascii=False),flush=True)
 return manifest
if __name__=='__main__':
 ap=argparse.ArgumentParser();ap.add_argument('--install',action='store_true');ap.add_argument('--checkpoint',action='store_true');args=ap.parse_args();build(args.install)
