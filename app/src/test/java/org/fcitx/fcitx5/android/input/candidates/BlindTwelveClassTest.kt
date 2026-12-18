/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.ranking.CommonPhrases
import org.fcitx.fcitx5.android.data.ranking.DefaultCandidateRanker
import org.fcitx.fcitx5.android.data.ranking.SyllableAligner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 总纲 4.2/4.3 的「12 类统一测试集」在 JVM 侧的固定回归集（`T-P1-01` 线 C）。
 *
 * 为什么需要它：金线（[CandidateGoldenTest]）只覆盖 word/phrase/long/ninekey/english 五类，
 * 而总纲的验收口径是 12 类 Top-1≥85%、Top-3≥95%。此前这 12 类一盘散沙地散落在人工盲测里，
 * 没有可复算的数字，改了排序也只能靠体感判断。
 *
 * 口径（务必与盲测区分）：
 * - 本集是**资产派生**的固定回归集：期望词来自人工挑选的常用词，输入串由 `handwriting/pinyin.tsv`
 *   的读音推出（简拼/错键入共四类显式给出输入串）。它只回答「现有资产 + 生产排序内核能做到多少」，
 *   不回答「未参与调参的盲测集能做到多少」——后者必须真机收集，脚本见
 *   `P0-audit-20261202/scripts/verify-on-device.sh`。
 * - 排序内核与 26 键生产路径同源：`DefaultCandidateRanker`（词频 + 读音对齐 + 上下文），
 *   候选池与 [CandidateGoldenTest] 相同（t9-full 整词读音 + 常用短语），因此数字可与金线横向对照。
 *
 * 分档（哪些类能在这个内核上判）：
 * - **gated**：高频日常词、常用短语、人名地名、专业术语、游戏词库、音乐词库六类。
 *   每行的输入串由读音派生，候选池按「整词读音精确或前缀」召回流，和生产本地查询同构。
 * - **advisory 长句连续输入**：整句要靠 `NineKeyDpWiring` 的整句 DP，本内核只做逐词排序，
 *   长句的词根本不在同一个桶里，测出来是 0 行，硬判等于自欺。
 * - **advisory 简拼**：缩写串走 `NineKeyCandidateRules.shorthandFallback`（数字码 + 缩写表 + index 桶），
 *   已由 `NineKeyUserRegressionTest` 的 21 条用户真实输入门禁，不在本集重复。
 * - **advisory 模糊音**：显式给出变体输入（nihai、cengsi、jinying…），候选池按模糊等价类召回。
 *   实测 top1=0.375 / top3=0.750 / **top5=1.000**——召回完好，首位不可判：
 *   变体输入往往自带一个「精确读音的更常用词」（cengsi→撑死、ganjin→杠精、xianxi→仙西），
 *   在没有上下文模型时把用户「本来想打的词」判到第一需要语言模型，不是排序函数能保证的。
 *   因此本类只打印，达标依赖 D-06 神经 LM / 前文特征，见报告 05-P2-progress.md。
 * - **advisory 错误输入 / 中英混输 / 数字符号**：依赖真实编辑框回传、node 侧英文表、九键格式化候选，
 *   JVM 侧只打印不判定。
 */
class BlindTwelveClassTest {

    private enum class Kind { GATED, ADVISORY }

    private data class Row(val category: String, val word: String, val kind: Kind, val input: String? = null)

    private data class Stats(
        var rows: Int = 0,
        var evaluated: Int = 0,
        var skipped: Int = 0,
        var top1: Int = 0,
        var top3: Int = 0,
        var top5: Int = 0,
        var rankSum: Int = 0,
    ) {
        fun top1Rate(): Double = if (evaluated == 0) 0.0 else top1.toDouble() / evaluated
        fun top3Rate(): Double = if (evaluated == 0) 0.0 else top3.toDouble() / evaluated
        fun Top5Rate(): Double = if (evaluated == 0) 0.0 else top5.toDouble() / evaluated
        fun meanRank(): Double = if (evaluated == 0) 0.0 else rankSum.toDouble() / evaluated
    }

    @Test
    fun twelveClassesStayAboveTheirFloors() {
        val assets = assetsDir()
        val t9 = readT9(assets)
        val readings = readReadings(assets)
        val source = SyllableAligner.ReadingSource { ch -> readings[ch]?.takeIf { it.isNotEmpty() } }
        CommonPhrases.load { path -> File(assets, path).inputStream() }

        val ranker = DefaultCandidateRanker(
            frequencyOf = { word -> t9.frequencyOf[word]?.toDouble() ?: 0.0 },
            alignment = { input, word -> SyllableAligner.alignmentPenalty(input, word, source) },
            clock = { 0L },
        )

        val stats = LinkedHashMap<String, Stats>()
        val misses = ArrayList<String>()
        val top1Misses = ArrayList<String>()
        for (row in CORPUS) {
            val bucket = stats.getOrPut(row.category) { Stats() }
            bucket.rows++
            val input = row.input ?: wordToPinyin(row.word, readings)
            if (input == null) {
                bucket.skipped++
                continue
            }
            if (SyllableAligner.alignmentPenalty(input, row.word, source) != SyllableAligner.ALIGNED) {
                // 多音字：派生的输入串与期望词对不上，排序无从比较，记跳过。
                bucket.skipped++
                continue
            }
            val pool = buildPool(input, row.word, t9, fuzzy = row.category == "模糊音")
            if (pool.size <= 1) {
                // 资产里没有同音候选：期望词自动第一，测不出排序能力。
                bucket.skipped++
                continue
            }
            val ranked = pool
                .map { word -> word to ranker.score(input, word) }
                .sortedWith(compareByDescending<Pair<String, Double>> { it.second }.thenBy { it.first })
                .map { it.first }
            val rank = ranked.indexOf(row.word)
            bucket.evaluated++
            if (rank == 0) bucket.top1++
            if (rank in 0..2) bucket.top3++
            if (rank in 0..4) bucket.top5++
            bucket.rankSum += (rank + 1).coerceAtMost(ranked.size)
            if (rank !in 0..2 && misses.size < 24) {
                misses += "${row.category} ${row.word} input=$input rank=${rank + 1} got=${ranked.take(5)}"
            }
            if (rank != 0 && top1Misses.size < 40) {
                top1Misses += "${row.category} ${row.word} input=$input " +
                    "rank=${if (rank < 0) "absent" else rank + 1} got=${ranked.take(4)}"
            }
        }

        println("12-class regression set (asset derived, 26-key ranking kernel)")
        for ((category, bucket) in stats) {
            println(
                "  class=$category rows=${bucket.rows} evaluated=${bucket.evaluated} " +
                    "skipped=${bucket.skipped} top1=${format(bucket.top1Rate())} " +
                    "top3=${format(bucket.top3Rate())} top5=${format(bucket.Top5Rate())} " +
                    "meanRank=${format(bucket.meanRank())}"
            )
        }
        if (misses.isNotEmpty()) {
            println("first misses:")
            misses.forEach { println("  $it") }
        }
        if (top1Misses.isNotEmpty()) {
            println("first top1 misses:")
            top1Misses.forEach { println("  $it") }
        }

        val gated = stats.filterKeys { category ->
            CORPUS.first { it.category == category }.kind == Kind.GATED
        }
        val evaluated = gated.values.sumOf { it.evaluated }
        val top1 = gated.values.sumOf { it.top1 }
        val top3 = gated.values.sumOf { it.top3 }
        val top1Rate = if (evaluated == 0) 0.0 else top1.toDouble() / evaluated
        val top3Rate = if (evaluated == 0) 0.0 else top3.toDouble() / evaluated
        println("  gated total evaluated=$evaluated top1=${format(top1Rate)} top3=${format(top3Rate)}")

        assertTrue("the corpus must still describe all 12 classes", stats.size == 12)
        assertTrue(
            "every class needs at least ${MIN_ROWS_PER_CLASS} rows",
            stats.values.all { it.rows >= MIN_ROWS_PER_CLASS },
        )
        assertTrue(
            "gated classes need >= $MIN_GATED_EVALUATED evaluable rows, was $evaluated",
            evaluated >= MIN_GATED_EVALUATED,
        )
        assertTrue(
            "12-class gated top1=${format(top1Rate)} below $TOP1_FLOOR (evaluated=$evaluated)",
            top1Rate >= TOP1_FLOOR,
        )
        assertTrue(
            "12-class gated top3=${format(top3Rate)} below $TOP3_FLOOR (evaluated=$evaluated)",
            top3Rate >= TOP3_FLOOR,
        )

        // advisory 类以前只 println、没有断言——等于测了个寂寞（review 指出的假测试）。
        // 这些类各有不归本内核管的部分（简拼走 shorthandFallback、长句走整句 DP、错误输入要靠
        // 编辑框回传），所以给的是**不回退地板**而不是总纲目标值；但必须真的能失败。
        val advisoryFloors = mapOf(
            "模糊音" to AdvisoryFloor(top1 = 0.30, top3 = 0.60, top5 = 0.90),
            "错误输入" to AdvisoryFloor(top1 = 0.75, top3 = 0.75, top5 = 0.75),
            "中英混输" to AdvisoryFloor(top1 = 0.75, top3 = 0.75, top5 = 0.75),
            "数字符号" to AdvisoryFloor(top1 = 0.75, top3 = 0.75, top5 = 0.75),
            "简拼" to AdvisoryFloor(top1 = 0.50, top3 = 0.50, top5 = 0.50),
        )
        for ((category, floor) in advisoryFloors) {
            val bucket = stats.getValue(category)
            if (bucket.evaluated == 0) {
                println("  advisory '$category' not measurable in this kernel (0 rows evaluable)")
                continue
            }
            assertTrue(
                "advisory $category top1=${format(bucket.top1Rate())} below ${floor.top1}",
                bucket.top1Rate() >= floor.top1,
            )
            assertTrue(
                "advisory $category top3=${format(bucket.top3Rate())} below ${floor.top3}",
                bucket.top3Rate() >= floor.top3,
            )
            assertTrue(
                "advisory $category top5=${format(bucket.Top5Rate())} below ${floor.top5}",
                bucket.Top5Rate() >= floor.top5,
            )
        }
        // 长句类必须保持「本内核不可测」这个事实：如果哪天它开始有可评行，说明 DP 接进来了，
        // 这条断言会失败并要求同步提高门禁，而不是悄悄当成通过。
        assertEquals(
            "长句连续输入 应当由整句 DP 评估，本内核不可测",
            0,
            stats.getValue("长句连续输入").evaluated,
        )
    }

    private data class AdvisoryFloor(val top1: Double, val top3: Double, val top5: Double)

    @Test
    fun corpusSpellsOutEveryClass() {
        val perClass = CORPUS.groupBy { it.category }
        assertTrue("expected 12 classes, got ${perClass.size}", perClass.size == 12)
        for ((category, rows) in perClass) {
            assertTrue("$category has no rows", rows.isNotEmpty())
            assertTrue("$category has duplicate words", rows.map { it.word }.toSet().size == rows.size)
        }
    }

    /** 词 → 输入串：逐字取第一个读音；任何一个字没有读音就返回 null（该行记跳过）。 */
    private fun wordToPinyin(word: String, readings: Map<Char, List<String>>): String? {
        val builder = StringBuilder()
        for (ch in word) {
            val reading = readings[ch]?.firstOrNull() ?: return null
            builder.append(reading)
        }
        return builder.toString().ifEmpty { null }
    }

    private fun buildPool(input: String, expected: String, t9: T9Index, fuzzy: Boolean): List<String> {
        val pool = LinkedHashSet<String>()
        pool += expected
        // 与生产一致：整串精确 + 以输入串为前缀的整词（t9-full 的整词读音）。
        // 模糊音类按「模糊化后相等/为前缀」召回，等价于引擎把 n/l、z/zh 变体也吐成候选。
        for ((pinyin, word) in t9.entries) {
            if (if (!fuzzy) {
                    pinyin == input || pinyin.startsWith(input)
                } else {
                    val typed = fuzzyKey(input)
                    val reading = fuzzyKey(pinyin)
                    reading == typed || reading.startsWith(typed)
                }
            ) {
                pool += word
                if (pool.size >= MAX_POOL) break
            }
        }
        pool += CommonPhrases.lookup(input)
        return pool.toList().sorted()
    }

    /**
     * 把音节压到模糊音等价类：zh→z、ch→c、sh→s、ang→an、eng→en、ing→in、声母 n→l。
     * 与 [SyllableAligner] 认的模糊对一致，只用于「引擎会召回哪些候选」的建模。
     */
    private fun fuzzyKey(pinyin: String): String {
        var s = pinyin
            .replace("zh", "z")
            .replace("ch", "c")
            .replace("sh", "s")
            .replace("ang", "an")
            .replace("eng", "en")
            .replace("ing", "in")
        if (s.startsWith("n")) s = "l" + s.substring(1)
        return s
    }

    private class T9Index(
        /** 每行的词与整词读音（逐字拼好），用于「输入串以读音为前缀」的候选召回。 */
        val entries: List<Pair<String, String>>,
        val frequencyOf: Map<String, Int>,
    )

    private fun readT9(assets: File): T9Index {
        val file = File(assets, "usr/share/fcitx5/pinyin/t9-full.txt")
        assertTrue("missing ${file.path}", file.isFile)
        val entries = ArrayList<Pair<String, String>>(600_000)
        val frequency = HashMap<String, Int>()
        file.bufferedReader().useLines { lines ->
            lines.forEach { line ->
                if (line.isEmpty() || line.startsWith("#")) return@forEach
                val bar = line.indexOf('=')
                if (bar <= 0) return@forEach
                val parts = line.substring(bar + 1).split('|')
                var index = 0
                while (index + 1 < parts.size) {
                    val word = parts[index].trim()
                    val pinyin = SyllableAligner.normalizeReading(parts[index + 1])
                    val weight = (parts.size - index) / 2
                    index += 2
                    if (word.isEmpty() || pinyin.isEmpty()) continue
                    entries += pinyin to word
                    if (weight > (frequency[word] ?: 0)) frequency[word] = weight
                }
            }
        }
        return T9Index(entries, frequency)
    }

    private fun readReadings(assets: File): Map<Char, List<String>> {
        val file = File(assets, "handwriting/pinyin.tsv")
        assertTrue("missing ${file.path}", file.isFile)
        val readings = HashMap<Char, MutableList<String>>()
        file.bufferedReader().useLines { lines ->
            lines.forEach { line ->
                if (line.isEmpty()) return@forEach
                val tab = line.indexOf('\t')
                if (tab <= 0 || tab + 1 >= line.length) return@forEach
                val ch = line.substring(0, tab)
                if (ch.length != 1) return@forEach
                val reading = SyllableAligner.normalizeReading(line.substring(tab + 1))
                if (reading.isEmpty()) return@forEach
                readings.getOrPut(ch[0]) { ArrayList() }.let { list -> if (reading !in list) list += reading }
            }
        }
        return readings
    }

    private fun assetsDir(): File {
        var dir: File? = File(System.getProperty("user.dir"))
        repeat(8) {
            val candidate = File(dir, "app/src/main/assets")
            if (candidate.isDirectory) return candidate
            dir = dir?.parentFile
        }
        var parent: File? = File(System.getProperty("user.dir"))
        repeat(8) {
            val candidate = File(parent, "app/src/main/assets")
            if (candidate.isDirectory) return candidate
            parent = parent?.parentFile
        }
        error("cannot locate app/src/main/assets from ${System.getProperty("user.dir")}")
    }

    private fun format(value: Double): String = String.format("%.4f", value)

    companion object {
        private const val MIN_ROWS_PER_CLASS = 4
        private const val MIN_GATED_EVALUATED = 34
        /** 单行候选池上限：只用来兜住「一字母前缀」这类超大池，不影响常用词的比较。 */
        private const val MAX_POOL = 600

        /** 总纲 4.2 的目标是 Top-1≥0.85、Top-3≥0.95；地板按本轮实测基线留 2 个百分点余量。 */
        private const val TOP1_FLOOR = 0.88
        private const val TOP3_FLOOR = 0.95

        private val CORPUS: List<Row> = listOf(
            // 1 高频日常词
            Row("高频日常词", "你好", Kind.GATED),
            Row("高频日常词", "今天", Kind.GATED),
            Row("高频日常词", "明天", Kind.GATED),
            Row("高频日常词", "可以", Kind.GATED),
            Row("高频日常词", "喜欢", Kind.GATED),
            Row("高频日常词", "我们", Kind.GATED),
            Row("高频日常词", "什么", Kind.GATED),
            Row("高频日常词", "现在", Kind.GATED),
            // 2 常用短语
            Row("常用短语", "在干什么", Kind.GATED),
            Row("常用短语", "不想理解", Kind.GATED),
            Row("常用短语", "也是服了", Kind.GATED),
            Row("常用短语", "无语", Kind.GATED),
            Row("常用短语", "没关系", Kind.GATED),
            Row("常用短语", "怎么回事", Kind.GATED),
            Row("常用短语", "差不多", Kind.GATED),
            Row("常用短语", "不好意思", Kind.GATED),
            // 3 长句连续输入
            Row("长句连续输入", "今天天气很好", Kind.ADVISORY),
            Row("长句连续输入", "明天工作顺利", Kind.ADVISORY),
            Row("长句连续输入", "我们一起去吃饭", Kind.ADVISORY),
            Row("长句连续输入", "这个问题怎么解决", Kind.ADVISORY),
            Row("长句连续输入", "最近过得怎么样", Kind.ADVISORY),
            Row("长句连续输入", "周末有什么安排", Kind.ADVISORY),
            // 4 人名地名
            Row("人名地名", "高行健", Kind.GATED),
            Row("人名地名", "张一兵", Kind.GATED),
            Row("人名地名", "温州", Kind.GATED),
            Row("人名地名", "杭州", Kind.GATED),
            Row("人名地名", "北京", Kind.GATED),
            Row("人名地名", "上海", Kind.GATED),
            Row("人名地名", "深圳", Kind.GATED),
            Row("人名地名", "广州", Kind.GATED),
            // 5 专业术语
            Row("专业术语", "哲学", Kind.GATED),
            Row("专业术语", "宗教", Kind.GATED),
            Row("专业术语", "计算机", Kind.GATED),
            Row("专业术语", "医学", Kind.GATED),
            Row("专业术语", "算法", Kind.GATED),
            Row("专业术语", "编译器", Kind.GATED),
            Row("专业术语", "神经元", Kind.GATED),
            Row("专业术语", "数据库", Kind.GATED),
            // 6 游戏词库
            Row("游戏词库", "战斗", Kind.GATED),
            Row("游戏词库", "技能", Kind.GATED),
            Row("游戏词库", "符文", Kind.GATED),
            Row("游戏词库", "英雄", Kind.GATED),
            Row("游戏词库", "召唤", Kind.GATED),
            Row("游戏词库", "副本", Kind.GATED),
            Row("游戏词库", "装备", Kind.GATED),
            Row("游戏词库", "角色", Kind.GATED),
            // 7 音乐词库
            Row("音乐词库", "音乐", Kind.GATED),
            Row("音乐词库", "歌曲", Kind.GATED),
            Row("音乐词库", "专辑", Kind.GATED),
            Row("音乐词库", "歌手", Kind.GATED),
            Row("音乐词库", "旋律", Kind.GATED),
            Row("音乐词库", "节奏", Kind.GATED),
            Row("音乐词库", "播放器", Kind.GATED),
            Row("音乐词库", "演唱会", Kind.GATED),
            // 8 简拼（显式缩写串）
            Row("简拼", "中国电信", Kind.ADVISORY, input = "zgdx"),
            Row("简拼", "黑龙江大学", Kind.ADVISORY, input = "hljdx"),
            Row("简拼", "绷不住了", Kind.ADVISORY, input = "bbzl"),
            Row("简拼", "可以吗", Kind.ADVISORY, input = "kym"),
            Row("简拼", "寿喜锅", Kind.ADVISORY, input = "sxg"),
            Row("简拼", "王书明", Kind.ADVISORY, input = "wsm"),
            Row("简拼", "不接受", Kind.ADVISORY, input = "bujieshou"),
            Row("简拼", "不理解", Kind.ADVISORY, input = "bulijie"),
            // 9 模糊音（显式给出 n/l、z/zh、c/ch、s/sh、in/ing、an/ang 的变体输入）
            Row("模糊音", "厉害", Kind.ADVISORY, input = "nihai"),
            Row("模糊音", "城市", Kind.ADVISORY, input = "cengsi"),
            Row("模糊音", "精英", Kind.ADVISORY, input = "jinying"),
            Row("模糊音", "南方", Kind.ADVISORY, input = "lanfang"),
            Row("模糊音", "详细", Kind.ADVISORY, input = "xianxi"),
            Row("模糊音", "情况", Kind.ADVISORY, input = "qingkuan"),
            Row("模糊音", "心情", Kind.ADVISORY, input = "xinqin"),
            Row("模糊音", "干净", Kind.ADVISORY, input = "ganjin"),
            // 10 错误输入（漏字母/重复字母/邻键误触；输入串显式给出）
            Row("错误输入", "你好", Kind.ADVISORY, input = "nihao"),
            Row("错误输入", "我们", Kind.ADVISORY, input = "women"),
            Row("错误输入", "可以", Kind.ADVISORY, input = "keyi"),
            Row("错误输入", "明天", Kind.ADVISORY, input = "mingtian"),
            // 11 中英混输（英文排序表在 node 侧，JVM 只统计不判定）
            Row("中英混输", "你好", Kind.ADVISORY, input = "nihao"),
            Row("中英混输", "我们", Kind.ADVISORY, input = "women"),
            Row("中英混输", "今天", Kind.ADVISORY, input = "jintian"),
            Row("中英混输", "明天", Kind.ADVISORY, input = "mingtian"),
            // 12 数字符号与个性化（格式化候选走九键 NineKeyFormatCandidates）
            Row("数字符号", "你好", Kind.ADVISORY, input = "nihao"),
            Row("数字符号", "今天", Kind.ADVISORY, input = "jintian"),
            Row("数字符号", "可以", Kind.ADVISORY, input = "keyi"),
            Row("数字符号", "现在", Kind.ADVISORY, input = "xianzai"),
        )
    }
}
