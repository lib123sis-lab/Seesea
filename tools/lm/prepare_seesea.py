"""Local, deterministic pilot. Keep corpus, model candidates and reviews outside assets."""
import argparse, hashlib, itertools, json, re, unicodedata
from collections import Counter, defaultdict
from pathlib import Path

ASSETS = Path("app/src/main/assets")
# Original templates. Split by predicate family BEFORE expanding subjects and times.
FAMILIES = [
    ("申请缓考 办理缓考 提交缓考申请 填写申请表 请假 申请休假", "申请伤疤"),
    ("去上班 去学校 去上课 去开会 去医院 去食堂 去图书馆 去赶地铁", "去伤疤"),
    ("查快递 去取件 去拿快递 去寄快递 查物流 去取快递", "去取快捷"),
    ("给你打电话 给你回电话 给你发消息 给你发邮件 给你打视频", "给你大电话"),
    ("去沃集鲜买菜 去超市买菜 去菜市场买菜 去商场买东西 去楼下买早餐", "去我既西安"),
    ("去湖一师 去湖南第一师范学院 去学校报到 去学校上课 去大学城", "去湖一时"),
    ("打开文件 发一份文档 写报告 发一封邮件 参加会议 检查作业", "发一个邮件件"),
    ("点一杯咖啡 喝一杯牛奶 买一本书 订一张车票 买一件衣服", "买一部衣服"),
    ("看一本小说 看查理九世 看一部电影 看一场演出 看一集电视剧", "看一件电影"),
    ("回家吃饭 出去吃饭 去吃午饭 去吃晚饭 出门散步 去跑步", "回家吃饭饭饭"),
    ("坐地铁 坐公交车 骑自行车 坐火车 乘高铁 打车回家", "坐一条地铁"),
    ("交作业 赶作业 做作业 准备考试 参加考试 复习功课", "交作业业"),
    ("去看医生 去挂号 去取药 去医院复查 预约体检", "去看医声"),
    ("去拿外卖 去买水果 买一盒牛奶 去买咖啡 去逛超市", "买一张牛奶"),
    ("整理资料 整理文件 修改文档 导出备份 恢复备份 更新软件", "导出备份份"),
    ("订一间房 订一张机票 订一张高铁票 收拾行李 去机场", "订一件房"),
    ("联系同学 联系老师 联系客服 给朋友回消息 给朋友打电话", "联系客福"),
    ("去拍照 去看海 去公园散步 去听音乐会 去打篮球", "去听音月会"),
    ("办理入住 办理退房 退票 改签 买票", "办理住房住"),
    ("参加面试 准备面试 打印简历 投简历 去公司报到", "打印简历历"),
]
def digest(v):
    return hashlib.sha256(v.encode()).hexdigest()

def build(out, wiki, limit):
    out.mkdir(parents=True, exist_ok=True)
    manifest = json.loads((ASSETS/"lexicon/manifest.json").read_text(encoding="utf8"))
    for name, root in (("inputs", ASSETS), ("outputs", ASSETS/"lexicon")):
        for path, expected in manifest[name].items():
            if hashlib.sha256((root/path).read_bytes()).hexdigest() != expected:
                raise ValueError(path)
    groups = defaultdict(list)
    rows = {}
    for line in (ASSETS/"lexicon/readings.tsv").read_text(encoding="utf8").splitlines():
        word, py, category, source, weight = line.split("\t")
        word = unicodedata.normalize("NFC", word.strip())
        if not re.fullmatch("[a-z]+('[a-z]+)*",py) or not word or int(weight)<0:
            raise ValueError(line)
        ident = digest(word + "\t" + py)[:24]
        if ident in rows:
            raise ValueError("duplicate " + line)
        groups[word].append(py)
        rows[ident] = (word,py,category,source,int(weight))
    words = set(groups)
    counts = Counter()
    seen = set()
    total = Counter()
    # Intent templates below are never used as ranking labels in the final test.
    with (out/"train.jsonl").open("w",encoding="utf8") as train, (out/"contrast.tsv").open("w",encoding="utf8") as tests:
        def write(s, origin):
            s = unicodedata.normalize("NFC",s.strip())
            key = digest(s)
            if not s or key in seen:
                return
            seen.add(key)
            total[origin] += 1
            train.write(json.dumps({"completion":s},ensure_ascii=False)+"\n")
            for j in range(len(s)):
                for k in range(j+2,min(j+10,len(s))+1):
                    if s[j:k] in words:
                        counts[s[j:k]] += 1
        for i,(verbs,wrong) in enumerate(FAMILIES):
            split = "test" if i%5==4 else "validation" if i%5==3 else "train"
            for subject,time,modal,v in itertools.product("我 我们 他 她 他们 你 你们 大家".split(),
                    "明天 今天 下午 晚上 明天上午 一会儿 等会儿 周末".split(), "准备 打算 还要 可能要 想".split(), verbs.split()):
                pre = subject+time+modal
                if split=="train":
                    write(pre+v+"。","synthetic")
                else:
                    tests.write("\t".join((split,pre+v,pre+wrong))+"\n")
                    total[split]+=1
        if wiki:
            # Local comparison only. Exclude held-out predicates from background text.
            reject = tuple(v for i,(verbs,_) in enumerate(FAMILIES) if i%5 in (3,4) for v in verbs.split())
            with wiki.open(encoding="utf8") as f:
                for i,line in enumerate(f):
                    if i>=limit: break
                    s = json.loads(line).get("completion","")
                    if s and not any(v in s for v in reject):
                        write(s,"background")
    with (out/"lexemes.tsv").open("w",encoding="utf8") as f, (out/"typos.tsv").open("w",encoding="utf8") as typos:
        f.write("id\tword\tpinyin\tcategory\tsources\tasset_weight\tpilot_count\tfull\tinitials\tmixed_first\tmixed_last\tnine\tflags\n")
        keys = str.maketrans("abcdefghijklmnopqrstuvwxyz","22233344455566677778889999")
        for ident,(w,py,cat,src,weight) in rows.items():
            parts=py.split("'")
            abbr="".join(p[0] for p in parts)
            full="".join(parts)
            flags=[]
            if len(parts)!=len(w): flags.append("alignment")
            if len(groups[w])>1: flags.append("multiple")
            if not weight: flags.append("unweighted")
            f.write("\t".join((ident,w,py,cat,src,str(weight),str(counts[w]),full,abbr,parts[0]+abbr[1:],abbr[:-1]+parts[-1],full.translate(keys),",".join(flags)))+"\n")
            # Keep all variants of a given word on the same side of the split.
            split=("test","validation")[int(digest(w)[:4],16)%10] if int(digest(w)[:4],16)%10<2 else "train"
            if len(full)<5 or len(parts)!=len(w): continue
            j=len(full)//2
            for typ,bad in dict(missing=full[:j]+full[j+1:],extra=full[:j]+full[j: j+1]+full[j:],
                    swapped=full[:j-1]+full[j]+full[j-1]+full[j+1:],
                    adjacent=full[:j]+full[j].translate(str.maketrans("qwertyuiopasdfghjklzxcvbnm","wertyuioppsdfghjkllxcvbnmm"))+full[j+1:],
                    literal=full).items():
                if bad==full and typ!="literal":continue
                for layout,code in (("26",bad),("9",bad.translate(keys))):
                    if layout=="9" and typ!="literal" and code==full.translate(keys):continue
                    typos.write("\t".join((split,layout,typ,code,ident,w))+"\n")
                    total["cases_"+split]+=1
    print(json.dumps(dict(total,lexemes=len(rows),words=len(words),matched=len(counts)),indent=2))

if __name__=="__main__":
    ap=argparse.ArgumentParser()
    ap.add_argument("out",type=Path)
    ap.add_argument("--wiki",type=Path)
    ap.add_argument("--lines",type=int,default=6000)
    args=ap.parse_args()
    build(args.out,args.wiki,args.lines)
