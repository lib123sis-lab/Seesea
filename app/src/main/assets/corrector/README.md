# 纠错混淆集（C1）

本目录是输入法「同音 + 形近」纠错候选的内置数据，由 `tools/corrector/build_confusion.py` 从 [pycorrector](https://github.com/shibing624/pycorrector) 的 confusion 数据生成。

## 来源与许可

- 上游：https://github.com/shibing624/pycorrector（数据文件 `pycorrector/data/same_pinyin.txt`、`pycorrector/data/same_stroke.txt`）
- 上游许可：Apache License 2.0（https://github.com/shibing624/pycorrector/blob/master/LICENSE）
- 本目录只保留「双方均为单个 CJK 基本区汉字」的无序字符对，不含上游的原始行；再分发时请随包保留上游许可声明。

## 文件

| 文件 | 含义 | 行数 | 字节 | sha256 |
| --- | --- | ---: | ---: | --- |
| `same_pinyin.tsv` | 同音字对（同音节，声调可不同） | 28763 | 230104 | `766edba45893af7cacf24eeb84e38f2ff63cd1342c628231aa269cc5cbf9f23c` |
| `same_stroke.tsv` | 形近字对（笔画/结构相近） | 2683 | 21464 | `b5e0a8335f2bf83a07d65e64cb0e2e537c7ee47ef0fc06d751e87fca152c92fd` |
| **合计** | | **31446** | **251568** | |

格式：UTF-8、LF、无 BOM，每行 `A<TAB>B`，同一对只出现一次，且 `A` 的码点小于 `B`。

## 过滤规则

1. `same_pinyin.txt`：每行是一个读音族（第 1 列同音同调、第 2 列同音异调），只在行内展开，因此每对都是同一拼音（声调可不同），不会产生纯异音对。
2. 双方都必须是单个汉字且位于 CJK 基本区（U+4E00–U+9FFF）。
3. 去掉自反对（A,A）与重复对；A→B 与 B→A 只保留一条。
4. 每类最多 `--limit` 对（默认 60000），按上游文件出现顺序截断。

## 生成

```bash
python tools/corrector/build_confusion.py --input-dir <pycorrector-data-dir> --output-dir app/src/main/assets/corrector --limit 60000
```

统计（含逐条丢弃数）见 `docs/development-v058/C1-confusion-sets.md`。
