"""Crop genuine head poses in fixed portrait slots; never rotate/translate a still."""
from pathlib import Path
import hashlib,json
from PIL import Image,ImageDraw,ImageFont
r=Path(__file__).resolve().parents[2];assets=r/'theme-assets';src=assets/'originals'
names=['阿德利企鹅八向注视姿态.png','阿德利企鹅八向凝视排.png']
centers=[[164,424,682,941,1200,1460,1721,1990],[169,433,697,962,1224,1491,1752,2012]]
frames=[];provenance=[]
for name,cs in zip(names,centers):
 image=Image.open(src/name).convert('RGBA');digest=hashlib.sha256((src/name).read_bytes()).hexdigest()
 for center in cs:
  box=[center-75,225,center+75,425]
  frame=image.crop(box).resize((96,128),Image.Resampling.LANCZOS)
  frames.append(frame);provenance.append(dict(source=name,source_sha256=digest,crop=box))
atlas=Image.new('RGBA',(1536,128))
for i,f in enumerate(frames):atlas.alpha_composite(f,(i*96,0))
runtime=r/'app/src/main/assets/theme/adelie';atlas.save(runtime/'sway.png',optimize=True);frames[4].save(runtime/'portrait.png',optimize=True)
# Continuous head sweep: right-looking strip low-to-high then left-looking strip high-to-low.
sequence=[4,5,6,7,6,5,4,3,2,1,0,15,14,13,12,11,10,9,8,9,10,11,12,13,14,15,0,1,2,3,4]
meta=json.loads((assets/'sources.json').read_text());meta['head_sway']=dict(slot=[96,128],atlas_size=[1536,128],frames=provenance,static_frame=4,sequence=sequence,idle_ms=6000,pose_ms=180,sitting_frames_available=False,notes='Original real head poses, fixed upper-body portrait crops and equal scale. No synthetic rotation, translation, regeneration, or sitting. Original alpha retained; design preview is not a device screenshot.')
for n in names:
 if not any(o['name']==n for o in meta['originals']):meta['originals'].append(dict(name=n,sha256=hashlib.sha256((src/n).read_bytes()).hexdigest()))
(assets/'sources.json').write_text(json.dumps(meta,ensure_ascii=False,indent=2)+'\n')
preview=[]
font=ImageFont.truetype('/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf',16)
for i in sequence:
 im=Image.new('RGB',(520,230),'#e8f3f8');d=ImageDraw.Draw(im)
 d.text((12,10),'DESIGN PREVIEW - NOT DEVICE SCREENSHOT',font=font,fill='#182b38')
 d.text((12,38),'Real original head poses / fixed portrait crop',font=font,fill='#182b38')
 d.ellipse((227,80,293,146),fill='#d7eaf3');f=frames[i].resize((48,64));im.paste(f,(236,80),f)
 d.text((12,169),'40dp avatar: head and chest, no toolbar resize',font=font,fill='#182b38')
 d.text((12,195),'No sitting pose exists in the supplied originals',font=font,fill='#182b38')
 preview.append(im)
preview[0].save(assets/'previews/head-sway-design.gif',save_all=True,append_images=preview[1:],duration=[1200]+[180]*(len(preview)-1),loop=0)
print('Packed 16 real portrait poses and labeled GIF design preview')
