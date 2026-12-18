#!/usr/bin/env python3
"""Declared opaque palette-role contrast; no rendered/disabled/alpha/device claims."""
from pathlib import Path
import re,json
r=Path(__file__).resolve().parents[2];s=(r/'app/src/main/java/org/fcitx/fcitx5/android/data/theme/PenguinTheme.kt').read_text()
values={n:(int(d,16)&0xffffff,int(l,16)&0xffffff) for n,d,l in re.findall(r'(\w+)=if\(dark\)\s*(0x[0-9a-f]+)\s*else\s*(0x[0-9a-f]+)',s)}
def lum(c):
 rgb=[((c>>n)&255)/255 for n in [16,8,0]];v=[x/12.92 if x<=.04045 else ((x+.055)/1.055)**2.4 for x in rgb];return sum(a*b for a,b in zip(v,[.2126,.7152,.0722]))
def ratio(a,b):
 x,y=sorted([lum(a),lum(b)]);return (y+.05)/(x+.05)
result={}
for index,name in [(1,'light'),(0,'dark')]:
 v={k:t[index]for k,t in values.items()}
 pairs={'main_key':(v['fg'],v['key']),'secondary_on_key':(v['alt'],v['key']),'alternative_key':(v['alt'],v['altKeyBackgroundColor']),'candidate':(v['fg'],v['bg']),'candidate_comment_and_toolbar':(v['alt'],v['bg']),'accent_key':(v['accentFg'],v['accent']),'ink':(v['fg'],0xf7fbfd if name=='light'else 0x152633)}
 result[name]={role:round(ratio(*p),2)for role,p in pairs.items()}
assert all(x>=4.5 for v in result.values()for x in v.values())
p=r/'tests/evidence/v047/palette-contrast.json';p.parent.mkdir(parents=True,exist_ok=True);p.write_text(json.dumps({'method':'WCAG sRGB luminance; opaque roles read from PenguinTheme.kt; excludes alpha/disabled/system UI/device rendering','ratios':result},indent=2));print(result)
