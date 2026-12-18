# word-bigram 生成器

`build_bigram.mjs` 从**本机**语料生成 `app/src/main/assets/ranking/word-bigram.bin`（词级 bigram 量化表）与同目录 `word-bigram.meta.json`。整个过程离线，只用 Node 标准库。

## 为什么需要两个词典

- `app/src/main/assets/usr/share/fcitx5/pinyin/t9-full.txt`：**只有多字词**（`22=啊啊|a'a`），不含任何单字。
- `app/src/main/assets/ninekey/t9-chars.tsv`：单字表（`62<TAB>马`）。不把这份表并进分词词典，分词器会把每个单字当成未知字符丢掉，
  生成的表里 `的`、`行`、`吧` 全缺，句内 bigram 基本等于没有。

## 语料

`t9-all.txt` / `t9-full.txt` 都是「键 → 词」索引，没有词序列。唯一有 running text 的本机语料是
`work/corpus/zhwiki.jsonl`（每行 JSON，正文在 `completion` 字段）。脚本默认读它，按 `--max-mb` 截断，
把截断情况如实写进 meta。

## 口语先验

维基百科不会写「行吧」，所以 `app/src/main/assets/ranking/common-phrases.tsv`（`拼音<TAB>词`）的 337 条日常短语
也参与统计：按**单字**计数并按固定分 `CURATED_PRIOR = 0.8`（log10 ≈ -0.097）追加到每个字的后继里，
且**追加发生在统计 top-N 之后**——否则 `行` 的十二个维基后继会把 `行 → 吧` 挤掉。

## 重新生成

```bash
# 默认：128MB 语料、词频 ≥ 20
node tools/lm/build_bigram.mjs

# 想覆盖更多语料（约 4 分钟）
node tools/lm/build_bigram.mjs --max-mb 512 --min-word-count 20
```

常用参数：`--dict`、`--chars`、`--corpus`、`--phrases`、`--max-mb`、`--min-word-count`、`--min-edge-count`、
`--max-successors`、`--max-vocab`、`--max-word-len`、`--phrase-weight`、`--out`、`--meta`。

## 文件格式（little endian）

```
header 64B
  magic "WBM1" | version u16 | flags u16 | vocab u32 | edges u32
  strOffsetsOffset u32 | strBlobOffset u32 | strBlobBytes u32 | unigramOffset u32
  edgeOffsetsOffset u32 | edgesOffset u32 | edgesBytes u32 | tokens u32 | totalBytes u32 | reserved
strOffsets  (V+1) * u32         # 词表按 UTF-8 字节序排序，读取端可以二分
strBlob     strBlobBytes
unigram     V * i16             # log10 P(word) * 1000，夹在 [-7, 0]
edgeOffsets (V+1) * u32         # 边下标，不是字节
edges       E * (u32 nextId, i16 score)   # log10 P(next|prev) * 1000，按 nextId 升序
```

`totalBytes` 必须等于文件长度；读取端 `WordBigram.kt` 会校验 magic、版本、各段边界、`strOffsets[0] == 0`、
`edgeOffsets[V] == edges`，任一项不符就整体降级为「空表、全 0 分」，不抛异常。

## 校验

`word-bigram.meta.json` 记录词数、边数、token 数、两份词典与语料来源、语料截断量、剪枝阈值、文件大小与 sha256。
改完生成器请重跑并把新的 sha256 一并提交，方便 review 时确认产物可复现。
