# 可复现手写对照语料

`corpus-v045.json.gz` 包含 974 个样本。中文参考轨迹来自维护包中 Tegaki simplified Chinese 0.3 的 `handwriting-zh_CN.xml`，原始 XML SHA-256 保存在语料内部；许可证见 `COPYING.tegaki`（GPL-3.0）。每个汉字仅一个外部参考写法，不代表用户自然手写。

78 个开发字样；512 个保留字样（排除开发字样与前期已观察的另一组512字）；64 个把保留字样的笔画强行连接的合成压力样本；10+300 条随机乱笔；8 个合成英文字母；空白和微小点各1个。选样/乱笔随机种子与生成方法在 `tools/handwriting/decision_probe.py`。64个连接样本用于调查确认阈值的回归，其正常分笔版本也在512字组内，因此这些组不是完全独立数据。

评估使用原 APK 的离线模型、实际 Java 几何归一化/CTC解码/决策代码；主机 Pillow 栅格化替代 Android Canvas，不能作为真机精度与延迟报告。测试语料不放进 APK。
