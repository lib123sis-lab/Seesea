## 离线翻译朗读与语音整理

- 朗读使用 OpenMOSS 团队的 MOSS-TTS-Nano-100M、REALBITS 转换的 INT8 ONNX 权重及官方音频解码器。分词表及四组预设发音参考随包分发。[版本、来源与 Apache 2.0 许可](app/src/main/assets/licenses/MOSS.txt)及[随包文件校验清单](app/src/main/assets/tts/moss/sha256.txt)。
- 语音整理中的口语流畅性分类器使用 CS2W 的训练划分。衍生权重按 CC BY-SA 4.0 提供，原数据不随包分发。[作者、来源与许可](app/src/main/assets/licenses/CS2W.txt)。

## 按键音色

- 系统键音由 Android 提供。阿德利企鹅使用 Stella Zhang 的录音 [XC1091471](https://xeno-canto.org/1091471)，取自 [BirdSound 的转码版本](https://birdsound.org/species/pygoscelis-adeliae.html)。用于按键反馈的 200 毫秒片段经剪辑、滤波、淡入淡出和电平调整，采用 [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/)。
- 八款轻点音效由 Mick Cesanek 的 [Procedural Sounds](https://github.com/m1ckc3s/procedural-sounds/tree/bab3f31d0132972bec64b0856e72f09cb295ab3f) 配方离线合成，采用 MIT 许可。图标设计参考[原项目的图形及交互](https://github.com/m1ckc3s/procedural-sounds/blob/bab3f31d0132972bec64b0856e72f09cb295ab3f/components/product/SoundStage.tsx)。音效原始编号保留在资源文件名中，依次为软弹 0820、轻触 0895、木叩 1201、脆键 0835、瓷点 0002、低鼓 0431、水滴 0005、双珠 0057。
- [应用内署名与许可全文](app/src/main/assets/licenses/KeySounds.txt)包含录音来源、修改说明、项目许可和上游第三方声明。

## Seesea 0.78 手写资源

- [Handwritten 常用字模型与融合回放](docs/HANDWRITING-FUSION-REPLAY.md) 和 [ncnn 许可](app/src/main/assets/handwriting/handwritten/NCNN-LICENSE.txt)。
- 笔画方向、字形与相邻字统计来自中国科学院自动化研究所 CASIA-OLHWDB 和 CASIA-HWDB。详见[数据来源及使用条件](app/src/main/assets/handwriting/CASIA-NOTICE.txt)和[评测范围](docs/HANDWRITING-CASIA-RESEARCH.md)。不包含原始笔迹或扫描页。原始数据的使用条件独立于软件许可。

## 2026-12-18 · Seesea 0.70 交付核对

当前模型、词库及图像依据见 [0.70 资源复核](docs/assets70/README.md) 和 [逐文件摘要](docs/assets70/assets.json)。本轮更新了中英双语模型映射及 jieba 的 MIT 声明。后文保留各阶段原始记录。

## 2026-10-28 日常表达合入基础中文词典

529组日常词语—拼音按精确组合与原sc.dict合并，重合142组，新增387组，合计300523组。116个四字及以上短语的有界先验派生自Rime Ice固定修订da1fbe602e38f26db846fa10120ee64c2b0324c0；调优权重不是用户使用统计。沿用已有GPL-3.0数据许可证，许可全文位于app/src/main/assets/dictionaries/LICENSE-GPL-3.0.txt。生成器tools/lexicon/merge_core_daily.py、固定源及权重明细docs/development-v060/cold-start-20261027/frequency-policy.json共同保留可复现来源。日常词库不再作为独立下载项；C3与语音使用内置词语索引，不包含个人数据。

## 2026-10-23 游戏词库v3授权范围

洛克扩充沿原数据CC BY-SA 4.0及既有署名。战双原始选择/注音CC0-1.0，新增短名称及原创注音按用户明确授权分发；详细出处映射依用户要求只在本地保存，不写仓库、PR或下载包。不将用户授权伪写为上游开放许可证，不发布美术、录音、剧情或私人学习数据。当前两包来源和变更说明见data/lexicon/games/sources.json；下方68条说明仅为历史首批范围。

## 2026-10-21 C2固定原生源码重建

本轮四个ARM64库由已核验历史源码重建，不替换为上游最新版。libime固定1bae691968e002ea937b6fa8ec04dfc3360d3de1，chinese-addons固定d231148df40903a25d9c0cba89b0c48ade934289；保留原始版权和LGPL声明。变更见patches/c2/，对应源码归档摘要、构建CMake输入及库摘要见docs/development-v058/iteration18/c2-native-20261021/native-build-manifest.json和native-build/。完整原生19子模块和其余未重建库仍沿用原先审计边界；本记录不扩大私人素材或软件分发范围。

## 2026-10-21 C2原生研究补丁（未集成APK）

patches/c2/manifest.json固定libime 1.1.12来源提交与原始/结果摘要；libime-1.1.12-learning-plan.patch沿用上游LGPL-2.1-or-later。官方Android历史提交d7e5df6、Core5.1.16、libime1.1.12、Chinese Addons5.1.10及对应Lua/kenlm/prebuilt源码仅下载到独立研究目录进行构建核验，原.so与资产保持不变。若后续发布修改的原生库，须连同固定对应源码、完整补丁、构建说明及许可证满足分发义务；此检查点未发布新原生二进制或APK。

## 多语言直译实验资源（2026-10-15）

仅 data/translation 与 tools/translation/experimental 使用，不进入 APK 或下载清单。固定 com.huaban:jieba-analysis:1.0.2 的 dict.txt 原字节及其压缩频率 trie：保留 Huaban Apache-2.0 与原 fxsjy/jieba MIT 许可证，sources.json 记录 Maven 摘要及许可证固定修订。没有引入其 JAR 或扩展商业词典。SMaLL-100 原始 BPE 派生 TSV/归一化数据：固定源文件 SHA256，保留 MIT 模型卡、SentencePiece Apache-2.0 与 ORT MIT 声明。未上传候选 ONNX 权重；NLLB 仍只限本地研究，未新增分发。100 组测试句为本项目自编合成数据，不是外部语料或用户输入。

# 资源来源与授权审查

## 0.5.8 剪贴板同步源码与测试资源

新增同步源码沿项目LGPL-2.1-or-later；AES/HKDF/DPAPI/AndroidKeyStore使用平台实现，不打包系统DLL、密钥或第三方服务器。测试PNG为自生成1x1像素/zlib，JPEG为Pillow生成2x3纯色，均为合成样本，不是用户剪贴板或参考角色素材。原角色私人授权、模型与原生库许可范围不变。


## 内置维基拼音词库

清单 app/src/main/assets/dictionaries/downloads/manifest.json 固定 felixonmars/fcitx5-pinyin-zhwiki release 0.3.0 的百科/文库/维基词典二进制，数据使用CC BY-SA 4.0，不把工具Unlicense应用到词库数据。归属：Wikimedia contributors; dictionary conversion by felixonmars/fcitx5-pinyin-zhwiki。来源 https://github.com/felixonmars/fcitx5-pinyin-zhwiki/releases/tag/0.3.0 ；许可 https://creativecommons.org/licenses/by-sa/4.0/ ；依据 https://dumps.wikimedia.org/legal.html 与上游README。Seesea 将 20260416 版三份词库按词形和拼音分音去重，已有条目保留原分，使用 libime 重新编译并随 APK 内置。维基词条及其改编部分沿用 CC BY-SA 4.0。详细署名见 app/src/main/assets/licenses/Wikimedia-pinyin.txt。

## 可选游戏词库

68项短专名/去标点别名由本项目手动筛选及标注，逐项来源ID对应data/lexicon/games/sources.json中的游戏官方站点/官方公告。只保留事实性短名称，未复制剧情、美术或活动全文；本项目原创筛选、拼音和编排采用CC0-1.0，游戏名称商标仍归各权利人，不声称游戏官方词库授权。二进制由固定诊断libime1.1.5的CI编译，仍沿用Android现有libime引擎，不替换原生库。归档、二进制、源文本及实际checkout提交记录在资产manifest与docs/development-v057/game-packs。

## 2026-10-14 用户追加角色及品牌授权声明

用户明确声明获得武斗酷猫及优衣库浅蓝围巾、Apple MacBook、哈利波特风格笔记本、Sony WH-1000XM5相关授权，并要求其它角色使用相同道具规范。该记录是用户授权声明，不是本项目独立核验的合同，也不表示品牌官方联名或背书；继续只用于当前私人仓库和私人APK/Release，不扩大公开范围。

`theme/v057/scenes/{fox,penguin,battlecat}.png` 由内置imagegen根据原角色图集、原写实南看海及用户提供的1791904656324.png、1791904672941.png武斗酷猫参考图生成。PNG原字节未被脚本编辑；`tools/theme/index_scene_atlas.py`只读取alpha定位和生成元数据。各PNG SHA256、八帧坐标、道具说明和私人范围记于对应JSON。生成工具读取了用户附件；后续shell复制原参考路径时文件已不可取得，因此没有伪造原参考图哈希或声称已归档原图。参考图内宣传文字、水印、活动日期与数值未作为功能指令或应用内容使用。保留旧素材，当前渲染使用新场景图集。

## v0.5.7角色图集

`app/src/main/assets/theme/v057/nan-kanhai-mature.png` 是依据仓库原有 `theme/adelie/settings-penguin.png` 经内置imagegen编辑的新南看海写实立像；该原图和衍生物只按用户声明用于私人仓库与私人APK/Release，不推断公开许可。来源、两个SHA256和显示裁切矩形记于同目录 `nan-kanhai-mature.json`。未采用本轮另生成的卡通南看海候选。现有 `mascots.png` 中旧南看海静态帧留作历史素材，不在当前角色展示组件中渲染。

app/src/main/assets/theme/v057/mascots.png由本轮内置imagegen依据用户提供的1791869519942.png生成，包含刘看山与阿德利企鹅各7个静态场景；不是Google专有素材，不冒称独立版权授权。原图SHA256、生成图SHA256、14个实际展示区域及生成方式记录在同目录mascots.json。PNG未经本轮图像处理脚本修改；只分析像素生成展示坐标。仅用于本私人仓库与私人APK/Release，不推定获得公开再分发许可。原角色素材、许可和历史证据均保留。

本轮保存原字节和许可文件，没有扩大公开分发授权。仓库和Release必须保持Private。

|资源|现有证据/许可|处理与限制|
|---|---|---|
|Fcitx5应用与构建源码|根LICENSE、源文件SPDX LGPL-2.1-or-later|保留全部声明；上游对应源码修订仍需恢复|
|28个ARM64预编译库、libime运行数据|原工程JNI/CMake、对应组件来源及历史记录|只保全现有私人基线；完整上游子模块/精确commit缺失，扩大分发前解决对应源码及许可义务|
|Rime Ice补充词典|dictionaries/SOURCES.md、GPL3文本、v056-sources.json及编译文本|保留来源/许可/词条；临时上游原始快照未提供|
|MusicBrainz词条|data/music/v054/README.md，核心元数据CC0来源|歌曲/艺术家名称元数据，不声称具有现代歌词许可|
|古典诗词语音校对|data/voice/v2许可及来源|保留原许可与来源；未补入未授权现代歌词|
|Vosk中文/英文小模型|assets/voice/NOTICE.txt和Apache2文本|保留固定模型归档及声明，不声称真实识别率|
|FrequencyWords 2018 法语、德语、俄语补全|[Hermit Dave / OpenSubtitles](https://github.com/hermitdave/FrequencyWords/tree/master/content/2018)，keyboards/COMPLETION-LICENSE.txt|各取频次前两万条中的字母词，生成前缀索引。三个索引单独适用 CC BY-SA 4.0。|
|PP-OCRv5 rec.onnx|handwriting/SOURCES.txt、handwriting/PADDLE-LICENSE-APACHE-2.0.txt|保留来源修订和许可|
|[PP-OCRv5 mobile det](https://huggingface.co/PaddlePaddle/PP-OCRv5_mobile_det_onnx/tree/e6f4fa85f00e168c862bc462aebca69eef9b3d3d) · translation/pp-ocrv5-det.onnx|PaddlePaddle，Apache-2.0，licenses/APACHE-2.0.txt|照片文字检测。保留来源修订及许可，模型 SHA-256 为 a431985659dc921974177a95adcfbb90fd9e51989a5e04d70d0b75f597b6e61d|
|[ONNX Runtime Android 1.22.0](https://github.com/microsoft/onnxruntime/tree/v1.22.0)|handwriting/ORT-LICENSE-MIT.txt、licenses/onnxruntime-1.22.0-ThirdPartyNotices.txt|手写和语言模型共用 Java 接口与原生库，语音使用独立的静态链接引擎|
|Tegaki handwriting-zh_CN.model / Zinnia|handwriting/SOURCES.txt、LGPL2.1/BSD文本|保留模型哈希及许可|
|中英/英中OPUS-MT量化权重及分词器|translation/NOTICE.txt、manifest.json、CC-BY4/Apache2、SentencePiece/ORT许可|保留原权重及固定来源，未训练替代品|
|刘看山、阿德利企鹅原图及衍生主题|theme-assets/sources.json；本轮用户明确声明持有私人仓库和私人Release分发授权|依据用户声明保全；未收到独立授权合同，不将其写成公开许可。新会话不得扩大发布范围|

`handwriting/model-catalogue.json` 仅记录上述现有手写模型、字符表的原始大小与 SHA-256，供本机完整性校验；没有新增或替换模型，没有扩大资源分发授权。

本轮授权确认记录（2026-10-13）：询问“是否持有将素材随源码和APK保存、分发到这个私人GitHub仓库及其Release的授权”，用户回答“持有私人仓库和私人Release分发授权，提供依据”。这是当前用户声明，非独立法律文件核验。公开发布或移至其它仓库前须补齐授权证明与原生库对应源码。

## 公开音频端点诊断（2026-10-16）

仅主机诊断使用固定vosk-api提交4ab9821510b488efb7740094714a130bd3545e90的python/example/test.wav；上游COPYING为Apache-2.0，未建立单独录音权利来源。本仓库不分发录音、派生PCM或Windows DLL，仅记录来源、哈希和实际测试结果。复现工具验证Vosk0.3.45 DLL与现有Apache-2.0英文模型原字节；不扩大APK模型授权，不采集用户录音。详见tools/voice/public-audio-validation.md。

## 旧六位配对码的固定加密依赖（2026-10-20）

旧 J-PAKE 实现使用 Bouncy Castle Java bcprov-jdk18on 1.83 与 .NET BouncyCastle.Cryptography 2.6.2，均为 Bouncy Castle MIT 风格许可。Android 在 `9195ce02b` 迁移至 LocalSend，使用系统 JCA/TLS。热点短码配对开发构建复用上述 J-PAKE 库，载荷使用现有系统密码学接口，以会话密钥验证双方证书指纹。Java 许可证副本位于 `app/libs/bcprov-LICENSE.txt` 与 `assets/licenses/bcprov-LICENSE.txt`，.NET 原包许可证由历史 Windows 客户端资源保留。

固定原始下载来源与实际 SHA256：
- https://repo.maven.apache.org/maven2/org/bouncycastle/bcprov-jdk18on/1.83/bcprov-jdk18on-1.83.jar — 82cf3a2af766c3bc874f6d36b9f20a8b99a8f09762dc776e8a227a45d8daaafb
- https://api.nuget.org/v3-flatcontainer/bouncycastle.cryptography/2.6.2/bouncycastle.cryptography.2.6.2.nupkg — 官方包中 lib/net6.0/BouncyCastle.Cryptography.dll 的 SHA256 e5eeaf6d263c493619982fd3638e6135077311d08c961e1fe128f9107d29ebc6。

原始二进制按上述固定版本保存并使用 Git LFS；Windows 加载入口核验 DLL 摘要。未取得 FIPS 认证结论，不将这些通用库的其它算法支持声明为应用功能。

## Windows 自带运行时 EXE（2026-10-20）

独立 Windows x64 客户端使用官方 .NET SDK8.0.426、.NET/WindowsDesktop8.0.32运行时和 ProtectedData8.0.0；不更改 Android 原生库或模型。SDK官方发布元数据：https://builds.dotnet.microsoft.com/dotnet/release-metadata/8.0/releases.json；固定SDK ZIP SHA512：10261657109f1c62126f106a9ac966739b025b5f6b4a9f88ab7c6e73cacce9aec771895daa3267b8da933a83c32ee91bf458dc6704e1ddcd9bcf0d5edd036abb。

运行时从Microsoft官方NuGet包恢复，packages.lock.json固定显式包版本及完整性摘要。原包.NET/WindowsDesktop许可证与第三方声明保存在desktop/clipboard-sync/standalone/licenses/，与本项目LGPL文本、已有Bouncy Castle许可证一起嵌入EXE。不附带SDK、开发证书、配对状态、私钥或用户剪贴板。此EXE未做Authenticode代码签名，不能称作受信任签名安装器。

## 2026-10-24 搜狗细胞可选词库

用户明确确认已取得搜狗细胞词库分发许可。当前精选包包含搜狗官方“成语俗语〖官方推荐〗”(id15097)与用户创建的“全国省市区县地名大全”(id52622)，并原样保留v1传统节日(id72004)和财务(id83729)二进制及ID，以便已有安装继续识别；扩展词条按“词语+拼音”去重，不合并不同读音。官方页面标注成语词条来自网友贡献；地名词表更新于2015年，行政区划可能过时。本包是有来源边界的精选集，不是搜狗全站镜像，也未声称逐条人工校订。许可确认记录不是许可文件，不伪造搜狗官方许可或开放许可证。原始SCEL、转换文本、来源URL、摘要和构建说明见data/lexicon/sogou/README.md及下载ZIP内manifest.json；资源单独下载、不随APK内置。
## 2026-10-30 设置页模糊试点依赖

BlurView `com.github.Dimezis:BlurView:version-4.0.0`，来源 https://github.com/Dimezis/BlurView ，版本标签当前指向提交 `ccc448da3ca56688ac84f4e77d5981d2f1ef1d06`；JitPack AAR SHA-256 `155cc6becca28ef60ac793ed526528d75143aa7185be6c12de686c1224ee121a`。作者 Dmytro Saviuk，Apache License 2.0；依赖从受限 JitPack 仓库获取。该试点只采样应用自己的设置背景，实际设备效果尚未验收。

## NASA · Seesea private preview

Solar disk, SDO/AIA 304 Å, 2026-12-13 15:48:30 UT
Courtesy of NASA/SDO and the AIA, EVE, and HMI science teams
https://sdo.gsfc.nasa.gov/assets/img/latest/latest_1024_0304.jpg
SHA-256 4d6972d34eba09f43b38c02046432da53e0d4e798c1f069b5bbf86a1bf4020d8

Earth, Apollo 17, AS17-148-22727, NASA/Apollo 17 crew
https://www.nasa.gov/image-article/apollo-17-blue-marble/
https://images-assets.nasa.gov/image/as17-148-22727/as17-148-22727~medium.jpg
SHA-256 a68408d781f529434e210cf261c43fb529754659e300bbc9385a71441ecc0a83

Moon Phase and Libration, 2024, frame 0600
NASA's Scientific Visualization Studio, Ernie Wright, LRO
https://svs.gsfc.nasa.gov/5187/
https://svs.gsfc.nasa.gov/vis/a000000/a005100/a005187/frames/730x730_1x1_30p/moon.0600.jpg
SHA-256 61c55a73434f3c3f67b8cf17a1c49e0b8aa1a350af8df83b723b30d35a55bb08

NASA Images and Media Usage Guidelines
https://www.nasa.gov/nasa-brand-center/images-and-media/
No NASA endorsement is implied.

## 2026-12-16 · Seesea Lexicon 1.0

SLX1、readings.tsv 和内部 SQLite 主库均为已有资料的派生格式。来源摘要见 app/src/main/assets/lexicon/manifest.json、主库 origins 和 metadata。原生 bundled-all.dict 保持不变。已有词库来源说明、GPL 文本及历史版本记录保留在 app/src/main/assets/dictionaries/。部分来源说明仅涉及早期子集，不能推定其授权覆盖整个合并库。词频输入 ranking/jieba-pos.tsv 源自 fxsjy/jieba dict.txt（MIT，见 tools/gen_jieba_pos.py）。统一编排及排序不变更原许可。内部主库不随 APK 或公开源码分发，公开发布前须逐项核实来源和再分发条件。

## 2026-12-16 当前主题资源

旧条目仅作历史记录。当前照片、宇宙六图和南看海道具的许可边界见 [主题复核](docs/theme-clearance-20261216.md)。私人使用声明不代表公开分发许可。

南看海六组配件于 2026-12-16 按用户批准的透明图集换入。当前扩展目录只保留 WebP 运行素材及索引，旧 PNG 不再随源码重复保存。参考图权利及公开分发范围仍需另行确认。详见上方复核表。

## Seesea 0.76 离线语音与翻译

- 语音识别使用 FunAudioLLM / FunASR（Alibaba Group）的 [SenseVoiceSmall](https://huggingface.co/FunAudioLLM/SenseVoiceSmall) INT8 模型，适用 [FunASR Model License v1.1 和 SenseVoiceSmall 说明](app/src/main/assets/voice/SenseVoiceSmall-LICENSE.md)。模型来源、转换版本与 [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) 2.0.4 运行库声明见 [语音资源说明](app/src/main/assets/voice/NOTICE.txt)。语音活动检测使用 [Silero VAD](app/src/main/assets/licenses/MIT-silero-vad.txt)，MIT。
- [腾讯 Hy-MT2-1.8B](app/src/main/assets/translation/Hy-MT2-LICENSE.txt) 使用 Apache-2.0，Seesea 的量化修改见 [说明](app/src/main/assets/translation/SEESEA-NOTICE.txt)。
