# Ranking evaluation (`tools/eval`)

把“靠截图/体感”换成可量化的 top-1 / top-3 门禁。三件套：

| 文件 | 作用 |
| --- | --- |
| `app/src/main/assets/eval/golden-candidates.tsv` | golden 集：`拼音<TAB>期望首选<TAB>可接受前3(逗号分隔)<TAB>类别` |
| `tools/eval/topk.mjs` | 读 golden + 一份“排序结果导出文件”，算 top1/top3/top5/mrr，按阈值与类别返回退出码 |
| `app/src/test/java/.../input/candidates/CandidateGoldenTest.kt` | JVM 单测：用生产排序内核 `DefaultCandidateRanker` 复算同一 golden，断言阈值 |

## Golden 集

格式（UTF-8 / LF / 四列，无表头；`#` 开头为注释）：

```
hangzhou	杭州	杭州	phrase
houxuan	候选	候选,后续	phrase
bushihenlijie	不是很理解	不是很理解	ninekey
```

- 第 1 列：拼音/输入串（小写、无声调、无分隔符；`ü` 写成 `v`）。
- 第 2 列：期望首选。
- 第 3 列：可接受的前 3（有序，首位必须等于第 2 列；可只有一项）。
- 第 4 列：类别，见下表。三列旧文件仍可读，视为 `uncategorized`。
- 去重按拼音；同一拼音只保留一行。

### 类别

| 类别 | 含义 | 门禁 |
| --- | --- | --- |
| `word` | 2–4 字常用词，来自 t9 桶头 | **gated** |
| `phrase` | 26 键验收 fixture + `common-phrases.tsv` 口语短语 | **gated** |
| `long` | 6–13 字长词（10+ 音节句子） | advisory |
| `ninekey` | 九键常见输入串（含 `bushihenlijie`、`houxuanshuchu`） | advisory |
| `english` | 26 键英文词 | **gated（node）**：`tools/eval/english-gate.mjs`；JVM 无拉丁读音表不评测 |

advisory 类别照常统计并打印，但不让构建失败：`long`/`ninekey` 的真实召回要在整句链路（下拉/引擎）上测，JVM 侧先看趋势。`english` 由 node 侧 `tools/eval/english-gate.mjs` 门禁（见下）。

### 来源（`build-golden.mjs` 生成，勿手改生成结果）

```
node tools/eval/build-golden.mjs                 # 写入 golden-candidates.tsv
node tools/eval/build-golden.mjs --dry-run       # 只打印
node tools/eval/build-golden.mjs --word-samples 1200 --long-samples 400
```

| 来源 | 类别 | 说明 |
| --- | --- | --- |
| `tools/ranking/golden-26key.tsv` | `phrase` | 26 键验收 fixture，取 `input/top1/top3`（`!word` 负例剔除） |
| `assets/ranking/common-phrases.tsv` | `phrase` | 口语短语表，文件顺序即优先级 |
| `assets/usr/share/fcitx5/pinyin/t9-full.txt` | `word` / `long` | 无词频列，用确定性代理：桶越大、桶内越靠前视为越常见；2–4 字取桶头，6–13 字从全部 pair 抽 |
| 内置 `nineKey` / `english` 列表 | `ninekey` / `english` | 文档化的九键串与英文常用词 |

生成器保证 `xingba→行吧`、`houxuan→候选`、`hangzhou→杭州`、`ganba→干吧/好吧`、`bushihenlijie→不是很理解`、`houxuanshuchu→候选输出` 在列；当前共 **2114 行**（word 1200 / phrase 406 / long 412 / ninekey 19 / english 77）。

## 导出文件与 `topk.mjs`

导出文件格式（由 app 侧或任一 ranker 产出，`最佳在前`）：

```
hangzhou	杭州,杭周,航舟
houxuan	候选,后续,勾选
```

```
node tools/eval/topk.mjs --export <file.tsv> \
    --min-top1 0.90 --min-top3 0.95 --gate word,phrase
```

- `--golden`：golden 路径（默认仓库内那份）。
- `--min-top1` / `--min-top3`：阈值，默认 0（只看指标不设门禁）；`--min-top5` 是 `--min-top3` 的兼容别名。
- `--gate word,phrase`：只对指定类别计阈值（默认全部）。
- `--category word`：报告只看一个类别。
- `--verbose`：打印全部失败行；默认只提示条数。
- `--json`：机器可读输出（含 `categories` 分项）。
- `--emit-perfect`：把 golden 自身写成“完全正确”的导出，用来验证门禁本身。

指标：

- `top1` = 期望首选正好是导出第 1 条；
- `top3` = 期望首选落在导出前 3 条（golden 第 3 列就是这里）；
- `top5` = 期望首选落在导出前 5 条（兼容旧口径）；
- `mrr` = 期望首选排名的倒数均值；
- golden 中存在、导出中缺失的拼音按 `rank=0` 记为 miss（导出被截断不会“刷高”分数）。

退出码：`0` 达标；`1` 未达标；`2` 用法错误。

```
node tools/eval/topk.mjs --export tools/eval/fixtures/perfect-export.tsv --emit-perfect
node tools/eval/topk.mjs --export tools/eval/fixtures/perfect-export.tsv --min-top1 0.95 --min-top3 0.99 --gate word,phrase   # exit 0
node tools/eval/topk.mjs --export tools/eval/fixtures/broken-export.tsv  --min-top1 0.95 --min-top3 0.99 --gate word,phrase   # exit 1
```

## JVM 门禁（`CandidateGoldenTest`）

不依赖 Android、不依赖设备：

- 候选池 = golden 该行 `top1 + top3` + t9 同拼音桶内全部词 + `CommonPhrases.lookup(pinyin)`，随后按文本排序（输入顺序不携带信息）；
- 频次 = `t9-full.txt` 桶内位置（`word -> max(桶大小 - 名次)`）；
- 读音表 = `assets/handwriting/pinyin.tsv`，注入 `SyllableAligner.ReadingSource`；
- 只评测“期望首选与拼音完全对齐”的行（多音字列入 skipped，`english` 无拉丁读音表 → 0 行可评，打印说明）；
- 打印每个类别的 `rows/evaluated/top1/top3` 与 `gated|advisory` 标记，未达标类别单独断言；
- 阈值（当前实现实测 − margin）：
  - gated 合计：top1 ≥ 0.94、top3 ≥ 0.97（实测 0.9746 / 0.9989，evaluated 1927）
  - `word`：0.97 / 0.98（实测 0.9974 / 1.0000，evaluated 1175）
  - `phrase`：0.85 / 0.97（实测 0.8729 / 0.9945，evaluated 362）

失败样例打印前 20 条（类别/拼音/期望/实际前 5）。

跑法：正常 Gradle 单测即可（`CandidateGoldenTest`），测试从 `user.dir` 上溯找 `app/src/main/assets`。

## English 门禁（node，`english-gate.mjs`）

`english` 行是拉丁词（`almost`），JVM 的 `SyllableAligner` 没有拉丁读音表，恒 skip，
所以门禁放在 node：`tools/eval/english-export.mjs` 复刻
`CandidateLayers.LatinCandidates.extract` + `T9EnglishSuggestions` + `NineKeyPinyinModel.syllables`，
导出 `input<TAB>candidates`，再交给 `topk.mjs --gate english` 计分。

```
node tools/eval/english-export.mjs --max-words 20000 --out work/english.tsv   # 生产同款模型
node tools/eval/english-gate.mjs [--verbose]                                 # 门禁（check-all.sh 步骤名 "english golden"）
```

生产与门禁共用同一个模型（2026-11-30 收口后，77 行 english golden）：

| 模型 | 含义 | 实测 top1/top3 | 阈值 |
| --- | --- | --- | --- |
| `runtime` | 加载完整 19,152 词 `t9-en.txt`；`LatinCandidates` 原词与最长后缀都给 | 0.8961 / 0.8961 | 0.87 / 0.87 |

阈值 = 实测 − 0.02。收口前分 `runtime`（只读前 2000 行、丢原词，0.4156/0.4156）与 `asset`
（全表但仍丢原词，0.7403/0.7403）两个模型；三处缺口（截断、后缀丢原词、12 个缺词）修掉后
合并为一个，`--runtime-only` 与 `--asset-only` 都指向它。

剩余缺口（规则层面，详见 `docs/development-v058/ENGLISH-GOLDEN.md`）：8 个词
（`camera`/`language`/`rain` …）按 `r`/`n`/`ng`/`er` 单字母音节可拆成拼音，被当作中文输入；
改判定会影响中文短串，需单独评估。

## 加用例 / 改门禁的流程

1. 把新词加进 `tools/ranking/golden-26key.tsv`（26 键验收）或 `assets/ranking/common-phrases.tsv`（口语短语），或内置 `nineKey`/`english` 列表；
2. `node tools/eval/build-golden.mjs` 重新生成 golden（重跑应字节一致）；
3. `node tools/eval/topk.mjs --export ... --emit-perfect` 刷新 fixture，再跑一次 topk 确认 exit 0 与 broken 的 exit 1；
4. 若阈值需要调整：改 `topk.mjs` 的调用参数与 `CandidateGoldenTest` 的常量（两处保持同一份数值），并在注释里记录实测值；
5. 跑 `CandidateGoldenTest` 确认 JVM 侧仍达标。

## 已知限制

- **这是排序门禁，不是召回门禁**：候选池来自 golden 自身的前 3 + t9 同拼音桶 + 短语表，衡量“给定合理候选集时的顺序”；召回要靠真机/引擎侧评测。
- `t9-full.txt` 没有词频列，分桶位置只是代理，抽样可能带入低频词（生成器优先大桶、桶首词以降低噪声）。
- `long`/`ninekey` 的 JVM 池只有词表自带的同拼音词，评不出整句链路的真实表现；它们的命中率偏高属正常，只作趋势参考。
- `english` 在 JVM 侧不评测（无拉丁读音表），由 `tools/eval/english-gate.mjs` 在 node 侧门禁；2026-11-30 收口后实测 0.8961/0.8961（补全表、原词与后缀同给、补 12 个缺词），此前为 0.4156/0.4156。
- JVM 阈值是回归下限，不是质量目标；真实质量以 `topk.mjs` 对 app 导出的评测为准（建议门禁 0.90/0.95）。

## 四字词原生回放

仅在专用模拟器运行。安装 debug 与 androidTest 包，关闭正在输入的编辑器。FcitxTest.fourCharacterReplay 需要同时传入 v058_isolated_engine=1 和 four_replay=1。它从内置 readings.tsv 中按无分隔全拼去重，保留每组首个四字四音节参照词，依次 reset、逐键输入、取前 16 个原生候选，再执行 ReadingPresentation.merge。结果在测试应用 cache/four.tsv。测试不选词，无真人输入数据。慢速模拟器可分机运行，单轮限时 30 分钟。

覆盖安装待比较版本并保留缓存，在同一模拟器运行 FcitxTest.rerankCapturedReadings 并传入 rerank_four=1，得到 cache/rerank.tsv。通过 adb exec-out run-as 导出两份文件至同一目录。执行 python tools/eval/four_replay.py 目录，检查配对是否相同以及 four-results.csv。名次 0 代表未进入记录的候选范围。

这项测试隔离内置词表和排序合并的影响，覆盖部分歌名和专名。参照词不同于真实用户意图，未收录的表达也可能成立。不能用结果估计实际输入准确率。个性化、上下文、九键数字碰撞、动态候选和屏幕可见性另测。

## 搜索框连续点按和双布局对照

使用空白的 Android 15 测试模拟器 seesea35_google，1080 × 2400 竖屏，打开系统设置的空搜索框。输出目录必须尚未创建。脚本检查模拟器名称、前台窗口和默认输入法。

- 九键中文起步运行 `python paired-emulator.py OUT --ranking`，依次捕获九键与二十六键各 21 组。按 RANKING 的预定目标人工核对每张截图，记录第一个完全匹配的位置。「我丢了」和「我丢」分开计。横栏不可见的项需要另查下拉。
- 二十六键中文起步运行 `python paired-emulator.py OUT --clear-restart`，提交首词后连续 5 次点击系统清空、立即输入 duomeinika、选择首项。每轮检查焦点控件文本严格等于「多梅尼卡」。
- IndexReplay 的 index-top1/3/5 按索引合并后的顺序累计命中数。它不包含原生引擎、用户历史及界面重排，单字使用单音节表补齐。句子仅统计分段可达性。
