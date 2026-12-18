from PIL import Image,ImageDraw,ImageFont
from pathlib import Path
import shutil,hashlib,json
r=Path(__file__).resolve().parents[2]; a=r/'theme-assets';(a/'originals').mkdir(parents=True,exist_ok=True);(a/'previews').mkdir(exist_ok=True)
src=a/'originals'; names=['阿德利企鹅六帧表情条.png','南看海：阿德利企鹅全身像.png','阿德利企鹅眺望南极海.png']

im=Image.open(src/names[0]).convert('RGBA'); frames=[]
for lo,hi in [(184,470),(490,777),(795,1076),(1095,1377),(1395,1678),(1697,1978)]:
 c=im.crop((lo,0,hi,724)); c=c.crop(c.getbbox());c.thumbnail((68,124),Image.Resampling.LANCZOS);f=Image.new('RGBA',(72,128));f.alpha_composite(c,((72-c.width)//2,126-c.height));frames.append(f)
atlas=Image.new('RGBA',(432,128))
for i,f in enumerate(frames):atlas.alpha_composite(f,(72*i,0))
p=r/'app/src/main/assets/theme/adelie';p.mkdir(parents=True,exist_ok=True);atlas.save(p/'blink.png');frames[0].save(p/'static.png')
(a/'sources.json').write_text(json.dumps({'originals':[{ 'name':n,'sha256':hashlib.sha256((src/n).read_bytes()).hexdigest()} for n in names],'crop_columns':[[184,470],[490,777],[795,1076],[1095,1377],[1395,1678],[1697,1978]],'atlas_size':[432,128],'slot':[72,128],'sequence':[0,2,3,2,0],'runtime_durations_ms':[8000,160,160,160,160],'notes':'原始素材裁切、等比缩放；角色未经重新生成。预览为设计示意，不是真机截图。'},ensure_ascii=False,indent=2))
font=ImageFont.truetype('/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf',24);small=ImageFont.truetype('/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf',17)
pal={'light':('#e8f3f8','#ffffff','#182b38','#246784','#d5e7f1'),'dark':('#101e29','#253846','#edf7fc','#8dcced','#304b5d')}
def render(mode,kind,frame=0):
 bg,key,fg,accent,alt=pal[mode];out=Image.new('RGB',(720,600),bg);d=ImageDraw.Draw(out)
 d.text((20,12),'DESIGN PREVIEW - NOT DEVICE SCREENSHOT',fill=fg,font=small);d.text((20,43),'Nankan Hai / '+mode+' / '+kind,fill=fg,font=font)
 d.line((0,140,720,140),fill=alt,width=2)
 if kind=='QWERTY':
  d.text((20,104),'<',fill=fg,font=font);f=frames[frame].resize((29,51));out.paste(f,(214,83),f)
  for x,t in [(294,'Clipboard'),(440,'Calculator'),(608,'More')]:d.text((x,105),t,fill=fg,font=small)
  rows=['qwertyuiop','asdfghjkl','^zxcvbnm<',['123','Emoji','Lang','Space','Enter']]
  for j,row in enumerate(rows):
   chars=list(row) if isinstance(row,str) else row;gap=8;w=(680-gap*(len(chars)-1))/len(chars)
   for i,ch in enumerate(chars):
    x=20+i*(w+gap);y=155+j*99;d.rounded_rectangle((x,y,x+w,y+89),radius=10,fill=key if j<3 else alt);box=d.textbbox((0,0),ch,font=font if len(ch)==1 else small);d.text((x+(w-box[2])/2,y+30),ch,fill=fg,font=font if len(ch)==1 else small)
 elif kind=='Handwriting':
  for x,t in [(18,'<'),(58,'CN'),(160,'Candidates'),(412,'Expand'),(520,'Undo'),(624,'More')]:d.text((x,105),t,fill=fg,font=small)
  d.rectangle((20,155,700,541),fill='#f7fbfd' if mode=='light' else '#152633')
  for pts in [[(205,280),(505,280)],[(345,210),(345,465)],[(345,280),(240,405)],[(345,280),(485,415)]]:d.line(pts,fill=fg,width=6)
 else:
  d.text((20,103),'< Calculator',fill=fg,font=font);d.text((25,155),'12 + 3 x 4',fill=fg,font=font);d.text((510,155),'= 24',fill=accent,font=font)
  rows=[['C','DEL','+/-','/'],['7','8','9','x'],['4','5','6','-'],['1','2','3','+'],['0','.','=','Insert']]
  for j,row in enumerate(rows):
   for i,ch in enumerate(row):
    x=20+i*172;y=213+j*67;d.rounded_rectangle((x,y,x+164,y+59),radius=9,fill=alt if i==3 or ch=='=' else key);d.text((x+50,y+15),ch,fill=fg,font=font)
 d.text((20,563),'Shared keyboard height; artwork stays outside the ink canvas.',fill=fg,font=small)
 return out
for mode in pal:
 for kind in ['QWERTY','Handwriting','Calculator']:render(mode,kind).save(a/'previews'/f'{mode}-{kind.lower()}.png')
for mode in pal:
 imgs=[render(mode,'QWERTY',i) for i in [0,2,3,2,0]];imgs[0].save(a/'previews'/f'{mode}-blink.gif',save_all=True,append_images=imgs[1:],duration=[2400,160,160,160,2400],loop=0)
print('Original assets packed; six static design previews and two animation previews generated.')
