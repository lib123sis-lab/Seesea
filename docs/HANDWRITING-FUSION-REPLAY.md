# 中文手写首选回放与方案取舍

## 这次改了什么

手写板和键盘手写共用 HandwritingFusion.corroborate。首轮笔顺预测照常显示，最终结果复用现有字形分类器输出，无新增模型、网络请求或额外推理。笔顺领先不明显时，只在前四项内移动已有汉字。OCR 首选至少 0.55 且字形分类器也支持它时才采纳。另一种情况是笔顺分差不超过 0.25，OCR 最高概率低于 0.8，且字形分类器只给出一个结果并得到 OCR 至少 0.2 的支持。

保留原始分数，跳过可疑轨迹、手动核验、强笔顺匹配及已按结构调整的领先项。候选触摸保护仍由各入口执行。早期试验仅凭图像高分改首选，会把“钶”误认作“铜”，已撤掉该分支。保留原补充候选机制，在 400 条标准开发轨迹上，它把前五命中从 373 提到 380。

## 方案对照

- [Tegaki](https://github.com/tegaki/tegaki) 和 [Zinnia](https://github.com/taku910/zinnia) 提供有序笔迹识别。项目已有 6,763 字笔顺模型，适合快速首轮返回。连笔和笔顺变化会削弱这路证据。
- [PaddleOCR PP-OCRv5](https://huggingface.co/PaddlePaddle/PP-OCRv5_mobile_rec_onnx) 依据图像识别，项目已有 ONNX 版本。保留图像和笔顺两条路径，增加既有字体分类器的交叉判断。
- [HanziLookup](https://github.com/gugray/hanzi_lookup) 提供 Rust 和 WebAssembly 实现。可作为独立笔迹匹配基线，暂未引入另一套运行时。[Stroke Input](https://github.com/stroke-input/stroke-input-android) 适合笔画编码输入，无法直接替代自由书写轨迹识别。
- [Make Me a Hanzi](https://github.com/skishore/makemeahanzi) 及 [Hanzi Writer Data](https://github.com/chanind/hanzi-writer-data) 提供标准笔画中线，本次仅用作本地评测，不随应用分发。
- [AI-FREE 繁体中文手写资料集](https://github.com/AI-FREE-Team/Traditional-Chinese-Handwriting-Dataset) 标注 CC BY-SA 4.0，可进一步评估对繁体图像分支的价值。未将其纳入本轮训练或发布。
- [IME_Test](https://github.com/HCIILAB/IME_Test) 提供输入法评测方法。该项目所述 SCUT-onHCCTestDB 面向学术研究。[CASIA](https://nlpr.ia.ac.cn/databases/handwriting/Application_form.html) 的免费研究授权也有使用限制。两者均未用来训练、评测或分发。下一轮需要有明确授权、可按书写者划分的真人笔迹，重点覆盖潦草连写、倒笔顺和简繁形近字。

## 回放范围

在相同的模型输出上比较变更前后，统计严格匹配，简繁不同也算错。主机用 Pillow 近似 Android Canvas，运行项目 ONNX、笔顺分类、字形分类、解码及默认单字融合。没有模拟上下文、键盘独有的字表外加权、分句、二次宽字重试或触控时序。参考笔迹与模板可能相似，模拟连笔是把相邻两笔相连并加横向倾斜。标准和连笔各组使用同一批字，不能作为独立真人样本计数。

前 400 字用于开发，接下来的 800 字和仓库留出集用于检查首轮方案。收紧规则后固定算法，另抽取后续 1,000 字作最终验证。首选命中变化与前五命中如下。

| 样本 | 条数 | 原首选 | 新首选 | 前五（前后相同） | 改对 | 改错 |
|---|---:|---:|---:|---:|---:|---:|
| development | 78 | 76 | 77 | 77 | 1 | 0 |
| heldout | 512 | 508 | 508 | 510 | 0 | 0 |
| median-dev | 400 | 362 | 365 | 380 | 3 | 0 |
| joined-dev | 400 | 325 | 333 | 363 | 8 | 0 |
| median-test | 800 | 702 | 708 | 769 | 7 | 1 |
| joined-test | 800 | 661 | 664 | 728 | 4 | 1 |
| median-validation | 1000 | 861 | 871 | 940 | 10 | 0 |
| joined-validation | 1000 | 804 | 808 | 881 | 4 | 0 |
| 合计 | 4990 | 4299 | 4334 | 4648 | 37 | 2 |

全部回放中出现的首选退步包括 惻→恻 枳→积。这些字仍保留在前五。

## 复现方法

在仓库根目录用 JDK 17、Python 3.12、numpy 2.3.5、Pillow 13.0.0、onnxruntime 1.22.0。下载 [hanzi-writer-data 2.0.1](https://registry.npmjs.org/hanzi-writer-data/-/hanzi-writer-data-2.0.1.tgz) 到临时目录并核对 SHA-256 为 `72baf3d82b114e60d6e40ea05f24d2262a05cd39d544e2f322ba2fceb7beff15`。以 PowerShell 运行，假设临时目录为 $bench，归档名为 medians.tgz。

```powershell
./gradlew.bat :app:compileReleaseKotlin :app:compileReleaseJavaWithJavac
$stdlib = (Get-ChildItem "$HOME/.gradle/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib/2.2.21" -Recurse -Filter 'kotlin-stdlib-2.2.21.jar' | Select-Object -First 1).FullName
$cp = "app/build/tmp/kotlin-classes/release;app/build/intermediates/javac/release/compileReleaseJavaWithJavac/classes;$stdlib;$bench"
javac -encoding UTF-8 -cp $cp -d $bench tests/handwriting/FusionReplay.java
python tools/handwriting/fusion_replay.py "$bench/medians.tgz" $cp "$bench/result.tsv"
```

TSV 各列依次为分组、目标字、轨迹类别、笔顺输出、图像输出、补充字形、原候选、新候选。回放只读取公开标准样本与仓库参考样本。
