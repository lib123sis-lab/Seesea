"""Offline IME replay fixtures. Run python tools/eval/replay.py cases.tsv [observations.jsonl [--by-source]].
Observations: one {"layout":"9","code":"...", "candidates":["..."]} per unique input.
No candidates are synthesized here. Share the same frozen TSV between builds.
"""
import csv
import json
import re
import sys
import unicodedata
from collections import Counter, defaultdict
from pathlib import Path

ASSETS = Path(__file__).resolve().parents[2] / "app/src/main/assets"
DICT = ASSETS / "dictionaries"
PIN = ASSETS / "usr/share/fcitx5/pinyin"
T9 = str.maketrans("abcdefghijklmnopqrstuvwxyz", "22233344455566677778889999")
HEAD = ("category", "layout", "mode", "code", "target", "source")


def fields(path):
    with path.open(encoding="utf-8-sig") as stream:
        for line in stream:
            if line.strip() and not line.startswith("#"):
                yield line.strip().split("\t")


def vocabulary():
    # Multiple sources can attest the same reading. generate() deduplicates queries.
    existing = set()
    valid = dict(fields(ASSETS / "pinyin/syllable-chars.tsv"))
    for name in ("verified-vocabulary", "daily-vocabulary", "personal-vocabulary", "common-readings"):
        for word, raw, *rest in fields(DICT / (name + ".tsv")):
            if word == "词语":
                continue
            parts = raw.replace(" ", "'").split("'")
            if name == "verified-vocabulary":
                if word in existing or len(parts) != len(word) or any(c not in valid.get(p, "") for c, p in zip(word, parts)):
                    raise ValueError((word, parts))
                existing.add(word)
            if len(parts) == len(word) and all(re.fullmatch("[a-z]+", p) for p in parts):
                yield word, parts, rest[0] if rest else "已有读音", name



def common_categories():
    # The original two-column asset groups topics without labels. Use named
    # endpoints rather than line numbers so insertions don't shift later topics.
    words = [row[0] for row in fields(DICT / "common-readings.tsv")]
    topics = {}
    for name, start, end in [
        ("地理", "杭州", "大峡谷"), ("餐饮", "米饭", "草莓"),
        ("社科人文", "马克思主义", "博物馆"), ("游戏", "王者荣耀", "再来一局"),
        ("日常交流", "今天晚上吃什么", "今天天气真好"),
        ("数码科技", "全拼", "深度思考"), ("地理", "浙江", "环球影城"),
        ("餐饮", "午餐", "蜜雪冰城"), ("社科人文", "历史", "聂耳"),
        ("游戏", "游戏", "游戏开发者"), ("品牌", "华为", "阿迪达斯"),
        ("药品名称", "布洛芬", "维生素"), ("历史人物", "李世民", "霍去病"),
        ("数码与品牌", "固态硬盘", "本田"), ("药品名称", "维生素片", "双氯芬酸钠"),
        ("历史人物", "孔子", "达尔文"), ("地理", "坦桑尼亚", "斐济"),
        ("数码科技", "蓝牙键盘", "长焦镜头"), ("地理", "八达岭长城", "南太行"),
    ]:
        first = words.index(start)
        last = words.index(end, first)
        for word in words[first:last+1]:
            if word in topics:
                raise ValueError(f"Overlapping common-reading topics near {word}")
            topics[word] = name
    return topics


def supplements():
    """Attested names only. Game results depend on optional packs being enabled.
    See data/lexicon/games/sources.json and data/music/v054/README.md.
    """
    for word, raw, category, recording_id in fields(DICT / "music-vocabulary.tsv"):
        if word != "词语" and recording_id:
            yield word, raw.split("'"), "音乐曲名", "musicbrainz"
    games = ASSETS.parents[3] / "data/lexicon/games"
    manifest = json.loads((games / "manifest.json").read_text(encoding="utf8"))
    for pack in manifest["packs"]:
        for record, in fields(games / (pack["id"] + ".txt")):
            word, raw, _ = record.split()
            yield word, raw.split("'"), "游戏扩展包", "optional-" + pack["id"]
    for year, word, raw in fields(DICT / "hotwords.tsv"):
        yield word, raw.split(), "历年热词", "hotwords-" + year


def generate():
    seen = set()

    def emit(category, mode, code, word, source):
        for layout, query in (("26", code), ("9", code.translate(T9))):
            key = layout, query, word
            if key not in seen:
                seen.add(key)
                yield category, layout, mode, query, word, source

    entries = {}
    categories = common_categories()
    for word, parts, category, name in vocabulary():
        if name == "common-readings":
            category = categories.get(word, category)
        entries.setdefault(word, (parts, category, name))
    char_codes = {}
    for word, reading in fields(ASSETS / "handwriting/pinyin.tsv"):
        code = unicodedata.normalize("NFD", reading).replace("u\u0308", "v")
        code = "".join(c for c in code if unicodedata.category(c) != "Mn")
        if re.fullmatch("[a-z]+", code):
            char_codes.setdefault(word, code)
            if len(seen) >= 7000:
                continue
            yield from emit("单字", "full", code, word, "handwriting")

    # Require the existing dictionary and Jieba frequency list to agree on the word.
    words = {row[0]: row[1] for row in fields(ASSETS / "ranking/jieba-pos.tsv") if len(row[0]) >= 2}
    readings = {}
    conversational = {}
    tech = {}
    devices = ("显卡", "数据库", "芯片", "计算机", "软件", "硬件", "算法", "键盘", "内存", "服务器",
               "网页", "互联网", "浏览器", "显示器", "鼠标", "打印机", "扫描仪", "加密", "路由器",
               "程序设计", "操作系统", "下载", "数据结构", "源代码", "文件夹", "笔记本电脑", "无线网络",
               "数码相机", "电池", "摄像头", "处理器", "移动通信", "蓝牙", "光纤")
    valid = dict(fields(ASSETS / "pinyin/syllable-chars.tsv"))
    for row, in fields(PIN / "t9-full.txt"):
        digits, value = row.split("=", 1)
        pairs = value.split("|")
        for word, reading in zip(pairs[::2], pairs[1::2]):
            if word in entries:
                continue
            bucket = readings
            if len(word) >= 3 and word.endswith("吗"):
                bucket = conversational
            elif word.startswith(devices) or word.endswith(devices):
                bucket = tech
            elif word not in words:
                continue
            parts = reading.split("'")
            if (len(parts) == len(word) and "".join(parts).translate(T9) == digits
                    and all(c in valid.get(p, "") for c, p in zip(word, parts))):
                bucket.setdefault(word, parts)
    for group, category in ((conversational, "口语问句"), (tech, "技术词组")):
        for word, parts in group.items():
            entries[word] = parts, category, "t9-full"
    for word, pos in words.items():
        if word in readings:
            entries[word] = readings[word], "地名" if pos == "ns" else "常用词", "jieba+t9"

    count = Counter()
    for word, (parts, category, name) in entries.items():
        if category == "常用词" and count[category] >= 10000:
            # Additional stress sets are labeled with Jieba's original POS.
            category = {"i": "成语", "l": "习用语", "nt": "机构名", "v": "动词",
                        "a": "形容词", "t": "时间词", "nz": "其他专名", "d": "副词",
                        "r": "代词", "z": "状态词", "s": "处所词", "j": "简称"}.get(words[word])
            if category is None:
                continue
        count[category] += 1
        full = "".join(parts)
        yield from emit(category, "full", full, word, name)
        if len(parts) < 2:
            continue
        initials = "".join(p[0] for p in parts)
        if count["initial"] < 5000 and initials != full:
            yield from emit(category, "initial", initials, word, name)
            count["initial"] += 1
        mixed = parts[0] + initials[1:]
        if count["mixed"] < 5000 and mixed not in (full, initials):
            yield from emit(category, "mixed", mixed, word, name)
            count["mixed"] += 1
        if count["typo"] < 5000 and len(full) >= 5:
            i = len(full) // 2
            if count["typo"] % 2 and full[i-1].translate(T9) != full[i].translate(T9):
                typo = full[:i-1] + full[i] + full[i-1] + full[i+1:]
                mode = "transpose"
            else:
                typo = full[:i] + full[i-1:]
                mode = "repeat"
            yield from emit(category, mode, typo, word, name)
            count["typo"] += 1

        if count["omission"] < 2500 and len(full) >= 6:
            i = len(full) // 2
            yield from emit(category, "omission", full[:i] + full[i+1:], word, name)
            count["omission"] += 1
        if count["adjacent"] < 2500 and len(full) >= 5:
            i = len(full) // 2
            letter = full[i]
            row = next(keys for keys in ("qwertyuiop", "asdfghjkl", "zxcvbnm") if letter in keys)
            j = row.index(letter)
            alternate = next((row[p] for p in (j-1, j+1) if 0 <= p < len(row)
                              and row[p].translate(T9) != letter.translate(T9)), None)
            if alternate:
                yield from emit(category, "adjacent", full[:i] + alternate + full[i+1:], word, name)
                count["adjacent"] += 1
        if count["interleaved"] < 5000 and len(parts) >= 3:
            query = "".join(part if i % 2 else part[0] for i, part in enumerate(parts))
            if query not in (full, mixed, initials):
                yield from emit(category, "interleaved", query, word, name)
                count["interleaved"] += 1

    # Keep supplements out of the initial/typo sample, and never overwrite
    # a core target with an optional reading.
    for word, parts, category, name in supplements():
        if word in entries or len(parts) != len(word) or len(word) < 2:
            continue
        if any(c not in valid.get(p, "") for c, p in zip(word, parts)):
            continue
        entries[word] = parts, category, name
        yield from emit(category, "full", "".join(parts), word, name)

    # Keep the original projected QWERTY mistakes for baseline comparisons.
    # Separately exercise real horizontal and vertical neighbours of the T9 grid.
    for word, (parts, category, name) in entries.items():
        if count["t9_neighbor"] >= 2500:
            break
        code = "".join(parts).translate(T9)
        if len(code) < 5 or ("9", code, word) not in seen:
            continue
        i = len(code) // 2
        digit = int(code[i])
        row, col = divmod(digit - 1, 3)
        nearby = [d for d in range(2, 10)
                  if abs((d-1)//3-row) + abs((d-1)%3-col) == 1]
        start = count["t9_neighbor"] % len(nearby)
        for d in nearby[start:] + nearby[:start]:
            query = code[:i] + str(d) + code[i+1:]
            key = "9", query, word
            if key not in seen:
                seen.add(key)
                count["t9_neighbor"] += 1
                yield category, "9", "t9_neighbor", query, word, name
                break

    # Mixed Latin and Chinese queries preserve the target's case.
    for code, target in [
        ("wifi密码", "WiFi密码"), ("usb接口", "USB接口"), ("pdf文件", "PDF文件"),
        ("word文档", "Word文档"), ("excel表格", "Excel表格"), ("ppt模板", "PPT模板"),
        ("android系统", "Android系统"), ("windows电脑", "Windows电脑"), ("ios版本", "iOS版本"),
        ("ai助手", "AI助手"), ("cpu温度", "CPU温度"), ("gpu加速", "GPU加速"),
        ("git仓库", "Git仓库"), ("python脚本", "Python脚本"), ("java开发", "Java开发"),
        ("api接口", "API接口"), ("json格式", "JSON格式"), ("html页面", "HTML页面"),
        ("gps定位", "GPS定位"), ("sim卡", "SIM卡"), ("ip地址", "IP地址"),
    ]:
        letters = "".join(c if c.isascii() else char_codes[c] for c in code)
        yield from emit("中英混输", "bilingual", letters, target, "manual")

    english = dict.fromkeys(row[0] for row in fields(PIN / "t9-en.txt") if re.fullmatch("[a-z]{2,}", row[0]))
    for word in list(english)[:5000]:
        yield from emit("英语", "english", word, word, "t9-en")


def scenario_sentences():
    """Synthetic end-to-end fixtures only. Never count them as single-word index misses."""
    categories = common_categories()
    slots = {"浙江区县": {}, "餐饮": {}}
    for word, parts, category, source in vocabulary():
        if source == "common-readings":
            category = categories.get(word, category)
        if category in slots and word not in {"午餐", "晚餐", "知味观", "沙县小吃"}:
            slots[category].setdefault(word, "".join(parts))

    times = [("今天", "jintian"), ("明天", "mingtian"), ("后天", "houtian"),
             ("周六", "zhouliu"), ("周日", "zhouri"), ("这周", "zhezhou"),
             ("下周", "xiazhou"), ("周末", "zhoumo"), ("周五", "zhouwu"), ("下个月", "xiageyue")]
    travel = [("我想去", "woxiangqu"), ("我们去", "womenqu"), ("你去不去", "niqubuqu"),
              ("我还在", "wohaizai"), ("我得回", "wodeihui")]
    food = [("我想买", "woxiangmai"), ("记得买", "jidemai"), ("帮我带点", "bangwodaidian"),
            ("我想尝尝", "woxiangchangchang"), ("你要不要", "niyaobuyao")]
    for group, verbs in (("浙江区县", travel), ("餐饮", food)):
        for word, reading in list(slots[group].items())[:50]:
            for time, prefix in times:
                for verb, action in verbs:
                    code = prefix + action + reading
                    for layout, query in (("26", code), ("9", code.translate(T9))):
                        yield group, layout, "sentence", query, time + verb + word, "synthetic"


def score(cases, observations, by_source=False):
    results = {}
    for obs in observations:
        key = obs["layout"], obs["code"]
        values = obs["candidates"]
        if key in results or not isinstance(values, list) or not all(isinstance(v, str) for v in values):
            raise ValueError(key)
        results[key] = values
    groups = defaultdict(Counter)
    for category, layout, mode, code, target, source in cases:
        label = layout + "/" + mode
        if by_source:
            label += "/" + source
        group = groups[label]
        group["cases"] += 1
        candidates = results.get((layout, code))
        if candidates is None:
            group["unobserved"] += 1
            continue
        group["observed"] += 1
        for k in (1, 3, 10):
            group[f"top{k}"] += int(target in candidates[:k])
        group["absent"] += int(target not in candidates)
    return groups


if __name__ == "__main__":
    path = Path(sys.argv[1])
    if len(sys.argv) == 2 or sys.argv[2] == "--sentences":
        cases = list(generate() if len(sys.argv) == 2 else scenario_sentences())
        with path.open("x", encoding="utf-8", newline="") as stream:
            writer = csv.writer(stream, delimiter="\t", lineterminator="\n")
            writer.writerow(HEAD)
            writer.writerows(cases)
        print(len(cases), "cases,", len({r[4] for r in cases}), "targets")
        print(Counter(r[0] for r in cases if r[1] == "26" and r[2] in ("full", "english", "bilingual", "sentence")))
    else:
        rows = fields(path)
        if tuple(next(rows)) != HEAD:
            raise ValueError("Invalid fixture header")
        with Path(sys.argv[2]).open(encoding="utf-8") as stream:
            print(json.dumps(score(rows, map(json.loads, stream), "--by-source" in sys.argv[3:]), indent=2))

