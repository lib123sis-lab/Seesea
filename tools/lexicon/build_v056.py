#!/usr/bin/env python3
"""Select attested requested vocabulary, retain native neutral scores and deduplicate."""
from pathlib import Path
import json,re,hashlib
ROOT=Path(__file__).resolve().parents[2];D=ROOT/'data/lexicon/v056'
CATEGORIES={
'餐饮零售服饰':'塔斯汀 蜜雪冰城 瑞幸咖啡 库迪咖啡 茶百道 沪上阿姨 霸王茶姬 茶颜悦色 古茗 喜茶 奈雪的茶 益禾堂 杨国福 张亮麻辣烫 海底捞 呷哺呷哺 巴奴毛肚火锅 德克士 华莱士 肯德基 麦当劳 汉堡王 萨莉亚 西贝莜面村 老乡鸡 乡村基 和府捞面 七分甜 绝味鸭脖 周黑鸭 良品铺子 三只松鼠 百草味 零食很忙 赵一鸣零食 名创优品 泡泡玛特 胖东来 盒马鲜生 奥乐齐 山姆会员店 迪卡侬 优衣库 无印良品 安踏 李宁 波司登 始祖鸟 萨洛蒙 斯凯奇 彪马 亚瑟士',
'药品名称':'对乙酰氨基酚 布洛芬 阿莫西林 阿奇霉素 头孢克肟 氯雷他定 西替利嗪 蒙脱石散 口服补液盐 奥美拉唑 雷贝拉唑 泮托拉唑 兰索拉唑 多潘立酮 甲硝唑 左氧氟沙星 维生素 滴眼液 生理盐水 氯化钠 葡萄糖 二甲双胍 阿卡波糖 氨氯地平 氯沙坦 缬沙坦 瑞舒伐他汀 阿托伐他汀 盐酸氨溴索 奥司他韦 玛巴洛沙韦 连花清瘟 感冒灵 云南白药 达克宁 芬必得 泰诺 散利痛 开瑞坦 思密达',
'数码汽车品牌':'鸿蒙 星闪 澎湃 小米汽车 理想汽车 蔚来汽车 小鹏汽车 零跑汽车 极氪 岚图 智界 问界 阿维塔 智己 深蓝汽车 腾势 方程豹 比亚迪 宁德时代 华为 小爱同学 荣耀 真我 努比亚 红魔 联想拯救者 惠普 戴尔 华硕 微星 技嘉 雷蛇 罗技 索尼 任天堂 大疆 影石 安克 萤石 宇树科技 石头科技 追觅科技 云鲸科技 猛士汽车 宝马 梅赛德斯奔驰',
'城市学校旅行':'重庆东站 重庆西站 长沙南站 昆明南站 大理古城 丽江古城 香格里拉 虎跳峡 玉龙雪山 泸沽湖 洱海 普达措 梅里雪山 雨崩 丙察察 苍山 抚仙湖 元阳梯田 西双版纳 傣族 洪崖洞 武隆天生三桥 长江索道 南山一棵树 橘子洲 岳麓山 岳麓书院 太平老街 靖港古镇 巴黎高等师范学院 巴黎高师 斯坦福大学 加州大学伯克利分校 清华大学 北京大学 中国人民大学 北京师范大学 华东师范大学 复旦大学 浙江大学 南京大学 武汉大学 中南大学 湖南大学 重庆大学 西南大学 云南大学 云南师范大学',
'音乐影视游戏人文':'五条人 万能青年旅店 痛仰 新裤子 二手玫瑰 草东没有派对 陈粒 赵雷 宋冬野 李志 万晓利 尧十三 马頔 房东的猫 告五人 逃跑计划 落日飞车 康士坦的变化球 椿 九连真人 海德格尔 梅洛庞蒂 维特根斯坦 萨特 加缪 福柯 德里达 德勒兹 哈贝马斯 本雅明 霍克海默 阿多诺 马尔库塞 阿伦特 伽达默尔 利科 罗蒂 罗尔斯 布迪厄 巴特 巴赫金 拉康 齐泽克 黑神话悟空 赛博朋克 艾尔登法环 崩坏星穹铁道 绝区零 鸣潮 原神 明日方舟 空洞骑士 双人成行 博德之门 荒野大镖客 霍格沃茨之遗',
'人工智能网络技术':'大语言模型 多模态模型 生成式人工智能 检索增强生成 模型上下文协议 提示词工程 上下文窗口 思维链 智能体 函数调用 向量数据库 嵌入模型 推理模型 量化模型 混合专家 知识蒸馏 参数高效微调 低秩适配 端侧模型 离线推理 语音识别 自然手写识别 输入法 笔画轨迹 分词器 词元 隐私计算 联邦学习 零知识证明 端到端加密 私有部署 容器化 持续集成 持续交付 可重复构建 深度求索 通义千问 豆包 文心一言 智谱 清言 月之暗面 混元 讯飞星火 千帆 火山引擎 硅基流动 魔搭社区',
'日常新词长词':'情绪价值 松弛感 搭子 显眼包 主理人 特种兵式旅游 反向旅游 断舍离 多巴胺穿搭 美拉德穿搭 新质生产力 数字游民 电子榨菜 赛博 具身智能 低空经济 谷子经济 国产替代 延迟退休 新能源汽车 自动驾驶 辅助驾驶 城市导航辅助驾驶 真无线耳机 固态电池 充电桩 换电站 充电宝 无线充电 隐私保护 权限管理 软件更新 应用分身 系统设置 无障碍服务 电池优化 后台活动 飞行模式 省电模式 深色模式 横屏模式 屏幕旋转 用户词库 个性化学习 候选排序 手掌误触',
}
up={}
for name in ['ext.dict.yaml','base.dict.yaml']:
 for i,line in enumerate((D/name).read_text().splitlines(),1):
  fields=line.split('\t')
  if len(fields)>=2 and re.fullmatch('[\u4e00-\u9fff]+',fields[0]) and re.fullmatch('[a-z ]+',fields[1]):
   up.setdefault(fields[0],("'".join(fields[1].split()),name,i))
# Exact proper-name independently attested in the official brand directory.
up['塔斯汀']=("ta'si'ting",'https://www.tasiting.com/about',0)
base={}
for line in (D/'daily-before.txt').read_text().splitlines():
 word,py,cost=line.rsplit(maxsplit=2);base[word,py]=cost
existing=set()
for name in ['modern-before.txt','sc-before.txt','personal-before.txt','daily-before.txt']:
 for line in (D/name).read_text().splitlines():
  f=line.rsplit(maxsplit=2)
  if len(f)==3:existing.add((f[0],f[1]))
rows=[];missing=[];present=[]
for category,words in CATEGORIES.items():
 for word in words.split():
  if word not in up:missing.append(word);continue
  py,source,line=up[word]
  if (word,py) in existing:present.append(word);continue
  base[word,py]='0';rows.append({'word':word,'pinyin':py,'category':category,'source':source,'line':line,'native_score':0})
(D/'daily-v056.txt').write_text(''.join(f'{w} {py} {cost}\n' for (w,py),cost in sorted(base.items())))
(D/'additions.json').write_text(json.dumps(rows,ensure_ascii=False,indent=2))
report={'upstream':json.loads((D/'upstream.json').read_text()),'new_words':len(rows),'already_present':len(present),'not_attested_not_added':missing,'dictionary_entries':len(base),'score':'native neutral zero; no toolbar pinning, language model unchanged'}
(D/'manifest.json').write_text(json.dumps(report,ensure_ascii=False,indent=2));print(json.dumps(report,ensure_ascii=False))
