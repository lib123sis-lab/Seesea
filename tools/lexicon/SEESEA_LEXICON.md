# Seesea Lexicon 1.1

这是内置中文拼音词库的构建与调试说明。主库用于本地维护和审计，手机只装运行索引。来源与分发条件沿用 RESOURCE_LICENSES.md 及上游各自声明。未经审计的主库仅供内部使用。

## 重建

在仓库根目录使用 Python 3.10+，无需网络或第三方包。源文件使用仓库的原始字节和 LF。常规修改词表后运行

```sh
python tools/lexicon/seesea_lexicon.py
python -B tools/lexicon/test_seesea_lexicon.py
node tools/check-ninekey-assets.mjs --check
node tools/contracts/check-descriptor.mjs
```

常规编译只读 t9-full.txt、六张补充表和 jieba-pos.tsv。主库另收录 libime 的完整原生词条。用同一版本的 libime_pinyindict 导出，以下路径只作示例，在私有工作目录保存中间文件。--master 不覆盖已有文件。换原生词库时需要复核来源、导出格式和 NATIVE_PAIR 两个 SHA-256。不同版本的导出行序或浮点格式可能不同。

```sh
libime_pinyindict -d app/src/main/assets/usr/share/fcitx5/pinyin/dictionaries/bundled-all.dict /tmp/native.txt
python tools/lexicon/seesea_lexicon.py --native-dump /tmp/native.txt --master /tmp/lexicon.sqlite --output /tmp/verify
python tools/lexicon/seesea_lexicon.py --from-master /tmp/lexicon.sqlite --output /tmp/roundtrip
```

三种途径的 full.slx、readings.tsv 和 manifest.json 必须逐字节相等。源文件以版本控制为准。--from-master 只读重放已审核的快照，不能把任意 SQL 改动直接发布。更新词条请先修改对应来源，再重建主库。Gradle preBuild 校验清单内的输入和输出。修改原生资产时另按项目规范更新 descriptor。

## 数据约定

- entries 以 NFC 词形和规范分音拼音为联合主键。保留大小写、多音词、简繁差异。ü 和 u: 统一为 v。origins 保存来源位、路径和哈希，按 entries.sources & origins.mask 追踪。tags 保留多个分类。metadata 保存输入摘要和格式版本。personal-vocabulary 是静态专业词表。个人输入、导入包和固定词保留在设备原有独立存储中。
- native_export 视图保留 libime 分数。frequency 独立取自仓库已有 Jieba 数据。补词分数为 round(16 × log2(1 + frequency)) 加日常 4 分或核验 1 分，两者不累加。无证据时为零，按源顺序稳定打平。没有用来源数量投票。该分数用于有限重排，不能当成独立训练的大语料模型。
- full_order、overlay_order 存放原始顺序。aliases 保留四个历史数字入口，额外入口不增加词频。SLX1 采用小端序，20 字节头含标识、音节数、键数、条目数和负载 CRC32。音节表后按数字键排序，桶含键长、行数、键串，行含 UTF-16 码元数、音节数、UTF-16LE 词形和 16 位音节索引。加载先验边界再发布，按需解码。九键紧凑表 t9-index 保持独立，短切片合并偏移和长度，超界回退原解析路径。
- CommonReadings 为二十六键、九键提供补词。SharedCandidateOrder 保护既有首项，在同一匹配层内排序。NineKeyChoicePolicy 保留完整混拼同组词，避免被短前缀挤走。横栏和下拉分别取候选，原生提交标识和会话校验继续使用原路径。语音同音校正只取原先参与校正的来源。
- 主库没有替换 libime 解码器、语言模型、所有简拼索引或个人学习层。不要将主库或原始导出放进 APK。发布前另行审核来源许可与署名。


## 1.1 审核规则

SLX1、五列 readings.tsv 和 SQLite 结构保持兼容。manifest 的 overlayTiers 覆盖去重后的补充词表。A 是现有语料频次 5000 以上的高频词，B 是频次至少 100 或标为日常用语的词，C 是经分类或人工复核的专名，D 是带领域来源或类别的其余词，E 是低频待复核词。C 优先于频次分层。U 仅供设备侧用户词标记，编译器不会读取用户数据。等级用于审核，不能据此直接删除词条。

MODERN_FLOORS 保存少量人工复核的词形和完整读音的排序下限。它不改写原始语料频率，不叠加多来源分数。REJECT_PAIRS 遇到确认的伪词时阻止生成，要求回查源表，不会一律删除同音词。词形禁止控制字符和不可见格式字符。tests/domains.tsv 含 22 类人工校对样本，工具测试核对来源、唯一性与编译产物，键盘匹配另由 CommonReadingsTest 验证。


## 合并成一个离线主库

以同一版本的内置资产、下载清单和游戏包清单为准。在上面的原生词库导出和基础主库建成后，可执行以下步骤。安装 libime 1.1.12 的机器负责导出五份来源数据。本地工作目录不放进仓库。

1. 在 packs 目录放置下载清单内的三个原始 .dict 和对应的两个游戏包。游戏包也可以沿用仓库 data/lexicon/games/distribution 下的原件。
2. 按清单里的 id 为五份导出文件命名。在 packs 目录运行例如 `libime_pinyindict -d zhwiki-20260416.dict zhwiki.txt`。脚本会校验二进制和文本两份摘要、字节数及条数。更新版本时应同时复核 EXPORTS 和对应的资源清单。
3. 在仓库根目录运行以下命令。最后一个参数为不存在的新文件。合并时重新生成正式运行索引并逐文件比对，校验通过才保留输出。

```sh
python -B tools/lexicon/consolidate.py /tmp/lexicon.sqlite /tmp/packs /tmp/Seesea.sqlite
python -B tools/lexicon/seesea_lexicon.py --from-master /tmp/Seesea.sqlite --output /tmp/replay
python -B -m unittest discover -s tools/lexicon -p 'test_*lexicon*.py'
python -B -m unittest discover -s tools/lexicon -p test_consolidate.py
```

主库保留以下查询方式。

- 使用 vocabulary 按词形和规范读音查找拼音词条，原生得分与来源独立存储。用 sources 与 origins.mask 的位交集查询全部出处，按需查询 tags、packs、pack_order 和 aliases。多来源不重复增加词频，异读同形与同音异形各自保留。bundled 代表至少一个内置来源，不能据此把其它来源的权重注入键盘。
- 使用 dictionary 按输入系统、编码和词形查询，保留日语、法语、德语、俄语、笔画、五笔、九键、快捷短语等不同编码空间。要恢复顺序和词性等详细信息，请查询 layouts 和 mappings。数字、混写品牌、英文缩略语等没有唯一分音的词在 literal 和 unsegmented 中保留。按词查询拼音时应优先使用有索引的 vocabulary。
- 使用 --from-master 按已核准的范围和次序重建 full.slx、readings.tsv 和 manifest.json。通过 --export-native 同时导出原生引擎的词形、分音和分值。外语和专用索引沿用各自构建工具。个人输入、备份、用户导入词和学习记录不属于发行主库。

文学词条以 verified-vocabulary.tsv 为核验入口。保留姓名中的父称、姓、名、惯用昵称与不同中译名，使用不带间隔号的拼音索引。核对整词、分段、简拼和普通同音词，尤其检查长于八字的姓名在完整拼音路径的召回。词条来源与运行时索引召回、候选栏实际名次、点选后上屏应分别记录。


## 内置拼音主词包

当前 bundled-all.dict 以原生词条为基础，按词形及完整分音拼音合并中文维基百科、维基文库、维基词典和两份游戏词表。相同词形的多种读音各自保留。已有记录保持原分，新收录的词沿用来源分值。同一份词条在多个来源出现不会叠加权重。五份来源仅用于核验和追溯，用户无须逐项启用。现有来源前缀 optional/ 是历史标识，覆盖检查以实表为准。

在合库结果中执行以下两条查询，都应为零。第一项查找缺少内置来源的词条。第二项单独检查原生引擎是否包含五份来源的每个词和读音。

```sql
SELECT count(*) FROM vocabulary WHERE NOT bundled;
SELECT count(*) FROM pack_order p
WHERE NOT EXISTS (SELECT 1 FROM native_export n
                  WHERE n.word=p.word AND n.reading=p.reading);
```

在空临时目录重建并核对原生文本。相同版本的 libime 可能因写入顺序生成不同的二进制布局，重新反解后的完整文本必须与经核验的发行版导出一致。替换发行二进制时仍须更新 NATIVE_PAIR、资源清单、来源及署名，核对包体、冷启动和候选质量。保留原生引擎不接受的快捷编码及语音专用数据在各自索引中。

```sh
python -B tools/lexicon/seesea_lexicon.py --from-master /tmp/unified.sqlite --output /tmp/check --export-native /tmp/check/native.txt
libime_pinyindict /tmp/check/native.txt /tmp/check/check.dict
libime_pinyindict -d /tmp/check/check.dict /tmp/check/check.txt
cmp /tmp/native.txt /tmp/check/check.txt
```

## 新场景词的筛选与同码顺序

日常短句、外出求助、校园、文艺、动漫与软件开发等补录项统一进入 verified-vocabulary.tsv 的“场景补录”段。只加入人工确认的完整词音，不批量拼装词根，不把个人输入或某个模拟用户身份作为特征。先查六张来源与 t9-full，纠正多音字、同形不同义和拼音边界后，再验证整词、数字全码、简拼及其同码原词。低频本身不构成删除依据。保留人名、术语与同音异译，纠正错误读音时按整词复核，不能全局替换单字读音。

在仓库根执行以下离线步骤。日常修改只重排标记之后的补录段。然后按文首生成运行资产，核对描述文件和资源清单。无须安装训练依赖。

```sh
python -B tools/lexicon/test_scene_order.py
python -B tools/lexicon/train_scene_order.py --write
python -B tools/lexicon/train_scene_order.py --check
python -B tools/lexicon/seesea_lexicon.py
python -B tools/lexicon/test_seesea_lexicon.py
```

train_scene_order.py 在已有全拼词里取首字母相同、词频相差至少三倍的词对。目标取自 Jieba，排除六张补充词表的词与存在多组首字母的词。特征来自 WBM1 和原全拼词表的单字及相邻字统计。按完整简拼码划分约 80% 训练、20% 测试，同码不得跨组。输出整词基准与成对逻辑回归的偏好准确率，平局按半分。只以训练分数确定新行之间的先后，原有行顺序、词频列、设备个人词、固定与学习记录保持原逻辑。完整词音同分时保留人工次序。APK 中无需加载额外模型。

离线比较衡量的是语料频率偏好。端上验收还须另列历史问题、补录新词、独立留出题、同音旧词，并区分末键后的早读、稳定首选、可见前三、展开页和最终编辑框。不可将测试题回填为训练样本，或以查到字典中的整词替代真实上屏。
