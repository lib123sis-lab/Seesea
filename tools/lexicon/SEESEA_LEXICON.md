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
