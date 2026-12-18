#!/usr/bin/env python3
"""Bounded round-robin recording metadata collection, CC0 core fields only.
Every successful page is atomically checkpointed. No tags, ratings, annotations,
search scores, lyrics or charts are retained. Original API titles stay unchanged.
"""
import argparse,json,pathlib,time,urllib.parse,urllib.request
ARTISTS=['周杰伦', '陈奕迅', '王菲', '张国荣', '邓丽君', '罗大佑', '李宗盛', '张学友', '刘德华', '黎明', '郭富城', '梅艳芳', '张惠妹', '孙燕姿', '梁静茹', '蔡依林', '萧亚轩', '莫文蔚', '林忆莲', '陈慧娴', '王力宏', '陶喆', '林俊杰', '潘玮柏', '吴克群', '周传雄', '任贤齐', '伍思凯', '庾澄庆', '张宇', '齐秦', '齐豫', '赵传', '周华健', '黄品源', '张信哲', '苏永康', '郑秀文', '容祖儿', '杨千嬅', '古巨基', '李克勤', '许志安', '陈小春', '谢霆锋', '郑中基', '方大同', '薛之谦', '华晨宇', '周深', '胡彦斌', '汪苏泷', '许嵩', '徐良', '许茹芸', '彭佳慧', '黄小琥', '江美琪', '蔡健雅', '辛晓琪', '戴佩妮', '孟庭苇', '张韶涵', '郭静', '范玮琪', '刘若英', '苏慧伦', '许美静', '刘惜君', '郁可唯', '徐佳莹', '艾怡良', '田馥甄', '杨乃文', '魏如萱', '魏如昀', '郑宜农', '曾轶可', '尚雯婕', '吉克隽逸', '谭维维', '崔健', '窦唯', '许巍', '朴树', '张楚', '郑钧', '汪峰', '唐朝', '黑豹', '轮回', '超载', '鲍家街四十三号', 'Beyond', '万能青年旅店', '痛仰', '新裤子', '刺猬', '草东没有派对', '落日飞车', '告五人', '苏打绿', '五月天', '陈绮贞', '张悬', '宋冬野', '赵雷', '马頔', '尧十三', '李志', '陈粒', '房东的猫', '好妹妹', '毛不易', '逃跑计划', '旅行团', '李健', '赵照', '万晓利', '小河', '野孩子', '伍佰', '张震岳', '陈升', '棉花糖', '椅子乐团', '甜约翰', '海龟先生', '声音碎片', '木马', '二手玫瑰', '重塑雕像的权利', '后海大鲨鱼', 'CarsickCars', '反光镜', '扭曲机器', '夜叉', '沼泽', '惘闻', '文雀', '花伦', '声音玩具', '马赛克', '丢火车', '盘尼西林', '橘子海', '夏日入侵企画', '霓虹花园', '达达乐队', '额尔古纳', '海来阿木', '刀郎', '凤凰传奇', '筷子兄弟', '水木年华', '羽泉', '动力火车', '南征北战', '小虎队', '飞儿乐团', '信乐团', '飞轮海', '温岚', '萧敬腾', '杨宗纬', '胡夏', '张碧晨', '李荣浩', '金玟岐', '王贰浪', '阿肆', '刘柏辛', '蔡淳佳', '蔡琴', '苏芮', '叶倩文', '凤飞飞', '王杰', '谭咏麟', '罗文', '黄家驹', '黄耀明', '达明一派', '卢冠廷', '许冠杰', '陈百强', '李寿全', '童安格', '郑智化', '陈明', '张清芳', '林志炫', '迪克牛仔', '高旗', '魏晨', '张杰', '魏新雨', '张蔷', '程璧', '张玮玮', '郭龙', '周云蓬', '苏阳', '刘东明', '洪启', '钟立风', '贰佰', '花粥', '柳爽', '陈鸿宇', '邵夷贝', '莫西子诗', '九连真人', '五条人', '沙子乐队', '杭盖', '低苦艾', 'Radiohead', 'Björk', 'David Bowie', 'Bob Dylan', 'Leonard Cohen', 'Joni Mitchell', 'Nick Drake', 'Elliott Smith', 'Sufjan Stevens', 'Bon Iver', 'Fleet Foxes', 'The Smiths', 'The Cure', 'Joy Division', 'New Order', 'R.E.M.', 'Nirvana', 'Sonic Youth', 'Pixies', 'My Bloody Valentine', 'Slowdive', 'Cocteau Twins', 'Portishead', 'Massive Attack', 'PJ Harvey', 'Kate Bush', 'Talking Heads', 'Pink Floyd', 'The Velvet Underground', 'Simon & Garfunkel']
ARTISTS=[a for a in ARTISTS if any('\u4e00'<=c<='\u9fff' for c in a) or a=='Beyond']
def atomic(path,value):
 tmp=path.with_suffix(path.suffix+'.tmp');tmp.write_text(json.dumps(value,ensure_ascii=False,separators=(',',':'))+'\n');tmp.replace(path)
def project(item,seed):
 # Whitelist only core identifying metadata; never retain supplementary/search fields.
 credits=[]
 for credit in item.get('artist-credit',[]):
  artist=credit.get('artist',{})
  credits.append({'id':artist.get('id',''),'name':artist.get('name',credit.get('name','')),'aliases':[{'name':alias['name']} for alias in artist.get('aliases',[]) if alias.get('name')]})
 return {'id':item['id'],'title':item['title'],'first_release_date':item.get('first-release-date',''),'artists':credits,'catalogue_seed':seed,'releases':[{'id':release.get('id',''),'title':release['title']} for release in item.get('releases',[]) if release.get('title')]}
def main():
 ap=argparse.ArgumentParser();ap.add_argument('--output',type=pathlib.Path,required=True);ap.add_argument('--pages',type=int,default=2);ap.add_argument('--target',type=int,default=10000);ap.add_argument('--max-seconds',type=int,default=900);args=ap.parse_args();deadline=time.monotonic()+args.max_seconds
 args.output.mkdir(parents=True,exist_ok=True);data=args.output/'recordings.json';progress=args.output/'progress.json'
 rows={x['id']:x for x in json.loads(data.read_text())} if data.exists() else {}
 state=json.loads(progress.read_text()) if progress.exists() else {'completed':[],'errors':[]}
 for page in range(args.pages):
  for artist in ARTISTS:
   if time.monotonic()>=deadline:
    print('STOP bounded collection deadline; progress resumable',flush=True);return
   key=f'{page}:{artist}'
   if key in state['completed']:continue
   if artist in state.get('catalogue_counts',{}) and page*100>=state['catalogue_counts'][artist]:continue
   query=f'artist:"{artist}" AND firstreleasedate:[1980 TO 2026]'
   url='https://musicbrainz.eu/ws/2/recording/?'+urllib.parse.urlencode({'query':query,'fmt':'json','limit':100,'offset':page*100})
   try:
    req=urllib.request.Request(url,headers={'User-Agent':'FcitxPersonalLexicon/0.5.4 (bounded CC0 metadata research)'})
    with urllib.request.urlopen(req,timeout=12) as response:result=json.load(response)
    for item in result.get('recordings',[]):rows[item['id']]=project(item,artist)
    state['completed'].append(key);state['unique_recordings']=len(rows)
    state.setdefault('catalogue_counts',{})[artist]=result.get('count',0)
    atomic(data,list(rows.values()));atomic(progress,state)
    print(f'checkpoint page={page} artist={artist} total={len(rows)}',flush=True)
   except Exception as exc:
    state['errors'].append({'page':page,'artist':artist,'error':str(exc)});atomic(progress,state);print(f'ERROR {artist}: {exc}',flush=True)
   from build_v054 import build
   derived=build(False,data)
   state['unique_music_spellings']=derived['unique_music_spellings'];atomic(progress,state)
   if state['unique_music_spellings']>=args.target:return
   time.sleep(1.05)
if __name__=='__main__':main()
