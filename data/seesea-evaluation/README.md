# Seesea 中文输入体验评测集

Copyright (c) 2026 Seesea contributors

SPDX-License-Identifier: LicenseRef-MITNC-1.0

独立编排的手工评测场景，仅含合成例句，不采集用户输入。依照 [MITNC-1.0](LICENSE) 分发。评测者在空白测试框中逐字母输入，在每一步检查首屏候选和点选结果。下表为判断目标，不代表已在所有设备上通过。

| 场景 | 输入 | 判断目标 |
|---|---|---|
| 谈论用餐 | jinjinyouwei | 进入末音节后成语保持首位，不凭空补一个语气词 |
| 询问数量 | jinjinyou | 能继续写“仅仅有两张票”，同时允许提前选择成语 |
| 阅读摘录 | jjyw | 简拼可以选到“津津有味”，不依赖先前选词 |
| 心情描述 | changjuekuiqian | 优先“常觉亏欠”，独立的 changjue 仍保留“猖獗” |
| 古文提问 | jiangnaizhihe | 识别“将奈之何”，检查 nai 与 lai 是否混淆 |
| 两行古诗 | yuqiongqianlimu | 逐键观察“欲穷千里目”，继续输入下一句时清空旧结果 |
| 日程安排 | womingtianqushangban | 尾音补齐后无“伤疤”，改末字时保留前文 |
| 等待取件 | daiqujian | 开始末音节时可选择“待取件”，完整拼音可提交 |
| 输入纠正 | jjywe | 混拼补全，应与 jjyw 指向同一个成语 |
| 双重读音 | chunmianbujuexiao | 春眠不觉晓中的“觉”按 jue 识别 |
