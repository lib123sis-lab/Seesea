# Seesea 手写模型与数据说明

本地学术研究覆盖 CASIA-OLHWDB、CASIA-HWDB 的 1.0、1.1、1.2 单字和 2.0、2.1、2.2 整页。使用[官方下载页](https://nlpr.ia.ac.cn/databases/handwriting/Download.html)的 POT、GNT、WPTT、DGRL 训练和测试归档，未重复使用同一批样本预提取的特征。全量指遍历这 28 个归档。单字分类只接受具有有效特征和可解码标签的汉字，符号、无效标签和没有有效轨迹的记录不计为训练汉字。测试集只用于验收。

## 权利和来源

数据来源为中国科学院自动化研究所。引用 C.-L. Liu, F. Yin, D.-H. Wang, Q.-F. Wang, CASIA online and offline Chinese handwriting databases, ICDAR 2011, pp. 37–41。

[学术使用条件](https://nlpr.ia.ac.cn/databases/handwriting/Application_form.html)限制样本用途并要求署名。应用“开源许可”列出了来源、引用、数据条件和原文链接。项目源码许可不改变数据条件。尚无额外公开分发授权，确认权重公开分发范围前不对外推送这些资产或发布包含它们的 APK。应用按默认路径读取本地聚合模型，无需额外 Gradle 参数。原始笔迹、扫描件、完整行文本和逐样本日志留在仓库外。

## 在线单字

9×9 网格记录八方向笔段，长距离采样点间插值。累积类别和与二阶矩，计算正则化的类内白化投影，类别中心量化为 int8。单模型共 6,938 类、6,205,796 字节。下表只测量方向分类器的量化资产，测试书写者与训练书写者无交集。

| 版本 | 训练人数 | 有效训练汉字 | 测试人数 | 有效测试汉字 | 首选 | 前五 |
|---|---:|---:|---:|---:|---:|---:|
| 1.0 | 336 | 1,297,977 | 84 | 324,538 | 224,371 | 279,173 |
| 1.1 | 240 | 898,573 | 60 | 224,559 | 149,642 | 190,288 |
| 1.2 | 240 | 734,356 | 60 | 183,827 | 136,411 | 162,217 |
| 合计 | 816 | 2,930,906 | 204 | 732,924 | 510,424 | 631,678 |

## 离线字形与文本

扫描单字归一化为 16×16 墨迹密度，经白化与量化后以 InkCentroids 读取。方向分差低于 0.05 时，扫描字形首选可补入原有前十之后。将其直接提前至方向第二位会损失部分前五命中，已放弃。主候选仍由笔顺、图像、方向等信号融合决定。扫描字形测试与在线轨迹存在同源书写者，两类样本数不得相加宣称独立书写者数量。

整页解析使用行标注，统计在线笔画数和离线行高，不训练整页 OCR。训练集跨在线和离线格式对完全相同行去重，连续汉字对须出现在至少四个不同的行中。只保存排序后的字对键。测试另外排除训练中见过的整行文本。多字组合的置信度相同时，主语言模型无支持才使用这个补充信号。字对覆盖率不代表识别率。

## 留出集与回放

离线扫描单字训练使用 816 位书写者的 2,979,670 个有效汉字，共 7,185 类。1.2 测试归档中 767-f.gnt 有 135 条零尺寸空记录，跳过后重新生成的资产散列一致。在线整页训练与测试分别为 4,072 和 1,020 页，离线分别为 4,076 和 1,015 页。保留 15,230 个字对，未重复行中在线命中 118,848 / 119,800，离线命中 31,513 / 32,346。

在相同的 3,600 条真人笔迹上，对照较早的 80 人方向模型与本轮融合结果。第一组 1,920 条首选 1,212 → 1,211，前五 1,552 → 1,560。第二组 960 条首选 606 → 607，前五 780 → 787。较少见字 720 条首选 257 → 298，前五 452 → 495。合计首选 2,075 → 2,116，前五 2,784 → 2,842。扫描补充放到前十之后，单独启用此信号在上述回放与另 3,000 条压力样本中没有改变前十命中数。

压力回放每组 1,000 条，最终标准、乱序、连写首选分别为 903、896、848。相对未加方向信号时，前五分别从 955、952、893 变为 946、945、931。仍需处理标准及乱序样本的前五退步。API 35 x86_64 模拟器独立方向分类中位耗时 5.26 ms，P95 为 6.62 ms，同机编译重负载时另一次 P95 达到 25.72 ms。未测手机端整条识别链路。

## 2026-12-23 分字检查

使用 1.1 test 的同一批 1,920 个单字，长边归一化到 100，笔间隔模拟为 50 ms，单笔 100 ms，分字宽度估计为 45。将相邻两个样本的左边缘间隔设为 120，组成 1,919 个双字。以准确命中笔画切分下标且没有额外分界为合格。单字未误切由 1,644 增至 1,884，双字边界命中由 1,227 增至 1,513。笔迹是真实采集，时序和双字组合是模拟条件。此项不衡量识别率和界面裁切。

## Ismantic/Handwritten 主机实验

[源码](https://github.com/Ismantic/Handwritten)提供 Java、JNI 和 NCNN 部署路径。[模型卡](https://huggingface.co/Ismantic/Handwritten)标注 Apache-2.0，CASIA 数据另有使用条件。先在主机加载模型卡的三份 NCNN 资产，核对发布散列。下文另列 Android 接入后的验证。测试使用 ncnn 1.0.20261020、CPU 两线程、关闭 Vulkan。将同一批在线笔迹用现有回放方法绘成灰度图，按作者公布的阈值 220 裁边、长边 56、居中到 64×64、前景归一化后推理。

| 样本 | 数量 | 字表覆盖 | 现有首选 / 前五 | NCNN 首选 / 前五 | 实验融合首选 / 前五 |
|---|---:|---:|---:|---:|---:|
| 1.1 test | 1920 | 1920 | 1211 / 1560 | 1630 / 1830 | 1465 / 1654 |
| 1.1 extra | 960 | 960 | 607 / 787 | 838 / 932 | 726 / 833 |
| 1.2 rare | 720 | 2 | 298 / 495 | 2 / 2 | 298 / 495 |
| 合计 | 3600 | 2882 | 2116 / 2842 | 2470 / 2764 | 2489 / 2982 |

融合保留字表外候选的位置，当原首选在字表内时，依次用新模型首选、原首选、新模型第二名、原有字表内序列去重填入字表内位置。模型前向耗时中位 0.61 ms、P95 0.87 ms，不含绘制、预处理、排序与 Android JNI。此方案在同一批样本上探索过多种策略，后续需另取未用书写者复核。数字不能代表实际用户分布。

运行时在目录下放置 model.ncnn.param、model.ncnn.bin、charset.json。回放目录放置 1.1Test.zip、1.2Test.zip 与现有回放的 verified-test.tsv、verified-extra.tsv、verified-rare.tsv。执行 `python tools/handwriting/compare_handwritten.py <模型目录> <回放目录>`。只输出聚合计数。

## Android 正式接入

手写板和键盘手写共用离线识别工作线程。仅对可信的中文单字路径及已切分的独立字组调用 Handwritten，保留整行、符号、疑似误触和用户会话选择机制。将原始笔迹归一化到 192×192，前景阈值为 220，长边收至 56 后放入 64×64 输入。NCNN 最多使用两条 CPU 线程。为兼容 ARM64 转译，链接同版本 ncnn 的 simpleomp 实现，避开 LLVM OpenMP 在 CPU 亲和性初始化时触发的中止。源文件位于 tools/handwriting/ncnn，线程池上限为 2。原首选不在 3,755 字表时延用原序。有常用字首选时，保留字表外位置，按新首选、原首选、新第二、原顺序去重填充，末尾保留被挤下的字。当原首选同时为新模型次选且两名原始分差小于 0.693 时，优先保留原首选。JNI 除前两名索引外还返回放大 1000 倍的分差，原生库必须和 Java 调用端一起更新。分组组词保留原始置信度，仅在排序时增加最高 0.025 的字对支持分。缺少库、初始化或推理报错时沿用原候选。随工作线程预热、闲置释放。

模型来自 [Ismantic/Handwritten](https://huggingface.co/Ismantic/Handwritten/tree/main/ncnn)，原始发布文件位于 app/src/main/assets/handwriting/handwritten，散列固定在 tools/assets70/audit.py。NCNN 采用 [20261020 Android CPU SDK](https://github.com/Tencent/ncnn/releases/tag/20261020)，ncnn-20261020-android.zip 的 SHA-256 为 62a9edb493ceb42a5c9cbf2d3a79b3f44bff06c625134ffb64d183dcc42c25fc。用 NDK 28.0.13004108 和 PowerShell 7 执行 `tools/handwriting/build-handwritten.ps1 -Sdk <解压后的ncnn-20261020-android目录>`。传入可选参数 `-EmulatorOutput <临时目录>` 可另生成 x86_64 验证库。正式包只用 ARM64，ELF LOAD 对齐 16 KiB。应用许可页包含模型、NCNN 和数据说明。

### 模拟器验证范围

API 35 x86_64 上用 tests/handwriting/CommonReplay.java 加载同一模型、生产版 InkGeometry、HandwrittenModel 和 CommonGlyphs。模拟器按原始笔迹重绘，原候选来自 FusionReplay 最后一列。此测试覆盖预处理、JNI、推理、候选合并和重载。未包含前台视图、异步取消和整句路由，也未测 ARM64 手机。

| 样本 | 原首选 | 新首选 | 原前五 | 新前五 | 首选纠正 | 首选退步 |
|---|---:|---:|---:|---:|---:|---:|
| 初测 3,600 | 2,116 | 2,494 | 2,842 | 2,991 | 490 | 112 |
| 另 12 位书写者 720 | 397 | 438 | 547 | 575 | 67 | 26 |
| 低分差复测 3,600 | 2,116 | 2,515 | 2,842 | 2,991 | 482 | 83 |
| 低分差复测 720 | 397 | 444 | 547 | 575 | 66 | 19 |

复测复用了上表两组笔迹和原候选，不能将四行相加。第二组是先前的留出样本，复测后不再是全新盲测。参见[专项复核记录](INPUT-QUALITY-24.md)。

独立测试使用 check、check2 和 check_rare，各 240 条。每组使用 fusion_replay.py 的同名 --casia 参数和 --directions，输出 verified-<分组>.tsv。前两组取 1.1Test.zip，第三组取 1.2Test.zip。运行 common_replay_input.py <数据目录> <本地临时文件> --holdout，将此二进制数据作为 CommonReplay 的标准输入，首个参数为含模型的 APK 路径。测试文件使用后清理，禁止打包原始样本。正方形的“日”在合成测试中易排成“曰”，需要继续核对近形字。

## 复现

使用 Python 3、NumPy、Pillow 和 JDK 17。在[回放环境](HANDWRITING-FUSION-REPLAY.md)中编译项目的 InkDirections、InkCentroids 和 tests/handwriting/PotFeatures.java。归档目录中 POT 和 WPTT 分别命名为 1.0Train.zip 至 1.2Test.zip、2.0Train.zip 至 2.2Test.zip，离线归档保留官网名称。工作目录使用新的本地目录，统计缓存仅用于特征代码相同的重复执行。

```powershell
python tools/handwriting/casia_full.py $archives $classes "$work/full"
python tools/handwriting/casia_gnt.py $archives "$work/full/assets/handwriting"
python tools/handwriting/casia_pages.py $archives "$work/full/assets/handwriting"
python tools/handwriting/fusion_replay.py "$archives/1.1Test.zip" $cp "$work/test.tsv" --casia test --directions "$work/full/assets/handwriting/directional.bin"
```

复核三份模型散列和留出集后只将 .bin 文件复制到 app/src/main/assets/handwriting。回放程序自动查找方向模型同目录下的 ink-raster.bin。可用 --casia extra 和 1.2Test.zip 的 --casia rare 复核另外两组。报告使用最终候选列，不能将回放工具的原始输出列当作上个发行版。
