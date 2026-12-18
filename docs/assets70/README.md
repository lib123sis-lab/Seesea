# 0.70 数据、模型与图像核对

2026-12-18。校验表覆盖 app/src/main/assets 的 602 个文件及语音压缩包内 4 个模型文件。另由 Gradle 合并的资源、原生库、res 目录和本机赞助目录有独立的交付范围。清单不读取个人剪贴板、词典、赞助配置。

## 复核方法

在项目根目录用 Python 3.10 或更新版本执行。

~~~sh
python tools/assets70/audit.py
python tools/assets70/audit.py --apk path/to/release.apk
~~~

第一条检查 [SHA-256 清单](assets.json)、Git LFS 实体、SLX 输入输出、手写目录与上游哈希。第二条另比对 APK 同名资源的内容，要求模型、许可及自然与人文和宇宙素材到位，并输出额外资源计数。更新资源后由维护者审核来源和变更，再单独执行 python tools/assets70/audit.py --write-lock，审查清单差异。哈希只代表字节一致。

## 来源与固化依据

| 文件或目录 | 依据及变更 |
|---|---|
| voice/bilingual | [csukuangfj 发布的 Zipformer 双语模型](https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-bilingual-zh-en-2023-02-20/tree/98590b7ed6443e77b714204da2757d75e1a642f4)，模型卡标注 Apache-2.0。encoder、decoder、joiner 三份 int8 ONNX 匹配发布方 LFS SHA-256。tokens.txt 匹配上游 Git blob 980dd6cd2d71532898b1eac4a4ac9a91302083b6。打包文件名见 voice/NOTICE.txt。 |
| voice/vad | Silero VAD，随包 licenses/MIT-silero-vad.txt。待反查精确上游修订。 |
| handwriting/rec.onnx | [PaddlePaddle PP-OCRv5 mobile](https://huggingface.co/PaddlePaddle/PP-OCRv5_mobile_rec_onnx/tree/ed152b8b495f84de93cda5709d768548a9127622)，Apache-2.0，匹配 inference.onnx 的 LFS SHA-256。 |
| handwriting/handwriting-zh_CN.model | [Tegaki 0.3 归档和 Zinnia 来源](../../app/src/main/assets/handwriting/SOURCES.txt)。核验模型目录 SHA-256。模型 LGPL-2.1 与引擎 BSD-3-Clause 分列。 |
| translation | [腾讯原版](https://huggingface.co/tencent/Hy-MT2-1.8B-1.25Bit-GGUF/tree/3f2fe202e781633b8c0210a88e6961719e76213e)，Apache-2.0。LFS SHA-256 与 [量化记录](../../tools/hy-native/README.md) 一致。部署版共享嵌入 Q6_K 改 Q4_K，修改声明在 translation/SEESEA-NOTICE.txt。 |
| lexicon | [SLX 1.1](../../app/src/main/assets/lexicon/manifest.json)，八份输入、两份派生输出。词频来自 jieba，随包补充 MIT 文本。Rime Ice 固定修订及 GPL 文本见 dictionaries/SOURCES.md 和 LICENSE-GPL-3.0.txt。 |
| fonts | 两套字体的来源及 OFL 文本见 [字体说明](../../app/src/main/assets/fonts/SOURCES.txt)。 |
| theme | [鲤白 CC BY-SA 4.0 摄影与原创美术、第三方摄影和科研影像](../../app/src/main/assets/theme/credits.txt)。保留海子原图。自然与人文和宇宙共 51 个文件含三份动态 WebP 素材。 |

## 公开分发前仍须补证

- 0.70 签名包内 emoji/ 有 261 个图像文件，含酷安 120、贴吧 63、哔哩哔哩 24、小红书 24、知乎 24、doge 5 和预览图 1。历史导入记录（PROJECT_STATUS-history-20261111.md） 记载了部分授权拼图。需确认适用公开源码、修改与二次分发的范围。
- 对照原始记录核实 t9-full.txt 和 bundled-all.dict 的合并来源、游戏词包授权范围、音乐词条及个人主题词条的发布范围。SLX 清单只记录输入摘要。早期 Rime Ice 说明仅覆盖明确列出的部分。
- 英语生成脚本和词频元数据指定 zhwiki.jsonl。尚缺快照日期、语料摘要及对应署名记录。另核对 word-lm-all-int8.onnx 训练输入、langmodel 统计表和原生语言模型的来源。
- 核对 [主题历史记录](../theme-clearance-20261216.md) 与当前图像。分开检查南看海参考图、影像中的第三方内容及各机构政策。射手、摩羯、水瓶标注 NASA 来源，未将其归入其余九张 ESA/Hubble 的 CC BY 4.0 声明。
