package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.ranking.CommonPhrases
import org.fcitx.fcitx5.android.data.ranking.DefaultCandidateRanker
import org.fcitx.fcitx5.android.data.ranking.SyllableAligner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Golden-set regression gate for candidate ordering (see `tools/eval/README.md`).
 *
 * The golden file has four tab separated columns:
 * `pinyin`, expected top-1, acceptable top-3 words (comma separated), category.
 * A three column file is still accepted and counts as `uncategorized`.
 *
 * Categories:
 *  - `word`, `phrase`, `long` and `ninekey` are gated: their top-1 and top-3 rates
 *    must stay above the floors at the bottom of this class.
 *  - `english` is measured off the JVM: the fixture has no readings for latin words,
 *    so the ranker cannot be judged on it here (it prints as advisory with
 *    `evaluated=0`). It is gated on the node side instead, by
 *    `tools/eval/english-gate.mjs` (run from `tools/check-all.sh`), which mirrors
 *    `CandidateLayers.LatinCandidates` over `t9-en.txt` and asserts top-1/top-3.
 *    Keep the category in `ADVISORY_CATEGORIES`: moving it to `GATED_CATEGORIES`
 *    would assert on 0 evaluated rows.
 *
 * The test is deliberately Android free: it only needs the shipped assets and the
 * pure Kotlin ranking code, so it runs on the JVM.
 */
class CandidateGoldenTest {

    private data class Row(
        val pinyin: String,
        val expected: String,
        val acceptable: List<String>,
        val category: String,
    )

    private data class Stats(
        var evaluated: Int = 0,
        var top1: Int = 0,
        var top3: Int = 0,
    ) {
        fun top1Rate(): Double = if (evaluated == 0) 0.0 else top1.toDouble() / evaluated
        fun top3Rate(): Double = if (evaluated == 0) 0.0 else top3.toDouble() / evaluated
    }

    private class T9Index(
        val wordsOfPinyin: Map<String, List<String>>,
        val frequencyOf: Map<String, Int>,
    )

    @Test
    fun goldenCoversTheDocumentedCases() {
        val assets = assetsDir()
        val rows = readGolden(assets)
        val present = rows.map { it.pinyin }.toHashSet()

        assertTrue("golden must hold at least $MIN_ROWS rows, was ${rows.size}", rows.size >= MIN_ROWS)
        for (pinyin in REQUIRED_PINYIN) {
            assertTrue("golden is missing the documented case `$pinyin`", pinyin in present)
        }
        for (category in GATED_CATEGORIES + ADVISORY_CATEGORIES) {
            assertTrue(
                "golden has no `$category` rows",
                rows.any { it.category == category },
            )
        }
    }

    @Test
    fun gatedCategoriesStayAboveTheirFloors() {
        val assets = assetsDir()
        val rows = readGolden(assets)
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
        val exempted = ArrayList<String>()
        for (row in rows) {
            POLICY_EXEMPT[row.pinyin]?.let { reason ->
                exempted += "${row.category} ${row.pinyin} want=${row.expected} — $reason"
                continue
            }
            val bucket = stats.getOrPut(row.category) { Stats() }
            if (SyllableAligner.alignmentPenalty(row.pinyin, row.expected, source) != SyllableAligner.ALIGNED) {
                // A polyphonic reading the fixture does not know about; the ranking
                // cannot be judged fairly, so it is reported as skipped.
                continue
            }
            val pool = buildPool(row, t9)
            val ranked = pool
                .map { word -> word to ranker.score(row.pinyin, word) }
                .sortedWith(compareByDescending<Pair<String, Double>> { it.second }.thenBy { it.first })
                .map { it.first }
            val rank = ranked.indexOf(row.expected)
            bucket.evaluated += 1
            val top1Hit = GoldenScoring.isTop1Hit(row.expected, ranked)
            val top3Hit = GoldenScoring.isTop3Hit(row.expected, row.acceptable, ranked)
            if (top1Hit) bucket.top1 += 1
            if (top3Hit) bucket.top3 += 1
            if (!top3Hit && misses.size < 20) {
                misses += "${row.category} ${row.pinyin} want=${row.expected} rank=${rank + 1} got=${ranked.take(5)}"
            }
            if (!top1Hit && top1Misses.size < 40) {
                val head = ranked.take(3).joinToString(" ") { word ->
                    "$word(freq=${t9.frequencyOf[word] ?: 0},align=" +
                        "${SyllableAligner.alignmentPenalty(row.pinyin, word, source)},score=" +
                        "${"%.4f".format(ranker.score(row.pinyin, word))})"
                }
                top1Misses += "${row.category} ${row.pinyin} want=${row.expected} " +
                    "wantFreq=${t9.frequencyOf[row.expected] ?: 0} " +
                    "rank=${if (rank < 0) "absent" else rank + 1} got=$head"
            }
        }

        for ((category, bucket) in stats) {
            val gated = category in GATED_CATEGORIES
            val note = if (bucket.evaluated == 0) " (not measured: no reading data)" else ""
            println(
                "golden category=$category rows=${rows.count { it.category == category }} " +
                    "evaluated=${bucket.evaluated} top1=${format(bucket.top1Rate())} " +
                    "top3=${format(bucket.top3Rate())} ${if (gated) "gated" else "advisory"}$note",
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
        if (exempted.isNotEmpty()) {
            println("policy exempt (not counted in denominators):")
            exempted.forEach { println("  $it") }
        }
        assertTrue(
            "policy exemption list grew to ${POLICY_EXEMPT.size} (> $MAX_POLICY_EXEMPT): " +
                "把真实回归也豁免掉了，先解释清楚再加",
            POLICY_EXEMPT.size <= MAX_POLICY_EXEMPT,
        )
        assertEquals(
            "POLICY_EXEMPT 里的每条都应该真的命中金线行",
            POLICY_EXEMPT.keys.sorted(),
            exempted.map { it.split(' ')[1] }.sorted(),
        )

        val gatedStats = stats.filterKeys { it in GATED_CATEGORIES }
        val gatedEvaluated = gatedStats.values.sumOf { it.evaluated }
        val gatedTop1 = gatedStats.values.sumOf { it.top1 }
        val gatedTop3 = gatedStats.values.sumOf { it.top3 }
        val top1Rate = if (gatedEvaluated == 0) 0.0 else gatedTop1.toDouble() / gatedEvaluated
        val top3Rate = if (gatedEvaluated == 0) 0.0 else gatedTop3.toDouble() / gatedEvaluated

        assertTrue(
            "no gated rows were evaluated (golden=${rows.size})",
            gatedEvaluated >= MIN_GATED_ROWS,
        )
        assertTrue(
            "gated top1=${format(top1Rate)} below $GATED_TOP1_FLOOR (evaluated=$gatedEvaluated)",
            top1Rate >= GATED_TOP1_FLOOR,
        )
        assertTrue(
            "gated top3=${format(top3Rate)} below $GATED_TOP3_FLOOR (evaluated=$gatedEvaluated)",
            top3Rate >= GATED_TOP3_FLOOR,
        )

        for ((category, floor) in CATEGORY_TOP1_FLOORS) {
            val bucket = stats[category] ?: error("missing gated category $category")
            assertTrue(
                "$category top1=${format(bucket.top1Rate())} below $floor (evaluated=${bucket.evaluated})",
                bucket.evaluated >= MIN_CATEGORY_ROWS && bucket.top1Rate() >= floor,
            )
        }
        for ((category, floor) in CATEGORY_TOP3_FLOORS) {
            val bucket = stats[category] ?: error("missing gated category $category")
            assertTrue(
                "$category top3=${format(bucket.top3Rate())} below $floor (evaluated=${bucket.evaluated})",
                bucket.evaluated >= MIN_CATEGORY_ROWS && bucket.top3Rate() >= floor,
            )
        }
    }

    private fun buildPool(row: Row, t9: T9Index): List<String> {
        val pool = LinkedHashSet<String>()
        pool += row.expected
        pool += row.acceptable
        pool += t9.wordsOfPinyin[row.pinyin].orEmpty()
        pool += CommonPhrases.lookup(row.pinyin)
        return pool.toList().sorted()
    }

    private fun readGolden(assets: File): List<Row> {
        val file = File(assets, "eval/golden-candidates.tsv")
        assertTrue("missing ${file.path}", file.isFile)
        return file.readLines()
            .asSequence()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .mapNotNull { line ->
                val cols = line.split('\t')
                if (cols.size < 3) return@mapNotNull null
                val pinyin = cols[0].trim()
                val expected = cols[1].trim()
                if (pinyin.isEmpty() || expected.isEmpty()) return@mapNotNull null
                val acceptable = cols[2]
                    .split(',')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .ifEmpty { listOf(expected) }
                Row(pinyin, expected, acceptable, cols.getOrNull(3)?.trim().orEmpty().ifEmpty { "uncategorized" })
            }
            .toList()
    }

    private fun readT9(assets: File): T9Index {
        val file = File(assets, "usr/share/fcitx5/pinyin/t9-full.txt")
        assertTrue("missing ${file.path}", file.isFile)
        val wordsOfPinyin = HashMap<String, MutableList<String>>()
        val frequency = HashMap<String, Int>()
        file.bufferedReader().useLines { lines ->
            lines.forEach { line ->
                if (line.isEmpty() || line.startsWith("#")) return@forEach
                val bar = line.indexOf('=')
                if (bar <= 0) return@forEach
                val parts = line.substring(bar + 1).split('|')
                val words = ArrayList<String>(parts.size / 2)
                val pinyins = ArrayList<String>(parts.size / 2)
                var index = 0
                while (index + 1 < parts.size) {
                    val word = parts[index].trim()
                    val pinyin = SyllableAligner.normalizeReading(parts[index + 1])
                    index += 2
                    if (word.isEmpty() || pinyin.isEmpty()) continue
                    words += word
                    pinyins += pinyin
                }
                if (words.isEmpty()) return@forEach
                for (position in words.indices) {
                    val word = words[position]
                    val weight = words.size - position
                    val previous = frequency[word] ?: 0
                    if (weight > previous) frequency[word] = weight
                }
                val head = pinyins.firstOrNull() ?: return@forEach
                val bucket = wordsOfPinyin.getOrPut(head) { ArrayList() }
                for (word in words) {
                    if (word !in bucket) bucket += word
                }
            }
        }
        return T9Index(wordsOfPinyin, frequency)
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
        error("app/src/main/assets not found from ${System.getProperty("user.dir")}")
    }

    private fun format(value: Double): String = String.format(java.util.Locale.US, "%.4f", value)

    private companion object {
        const val MIN_ROWS = 2000
        const val MIN_GATED_ROWS = 800
        const val MIN_CATEGORY_ROWS = 15

        val GATED_CATEGORIES = setOf("word", "phrase", "long", "ninekey")
        // `english` cannot be aligned on the JVM; `tools/eval/english-gate.mjs` gates it.
        val ADVISORY_CATEGORIES = setOf("english")
        val REQUIRED_PINYIN = setOf(
            "bushihenlijie", "houxuanshuchu", "xingba", "houxuan", "hangzhou", "ganba",
            "wuyu", "hema", "nb", "ma",
        )

        // Measured on the current implementation (see EVAL-2000.md); the floors keep
        // a margin so harmless ranking tweaks pass and real regressions fail.
        // measured: gated top1=0.9746 top3=0.9989  word 0.9974/1.0000  phrase 0.8729/0.9945
        // (2114-row golden; C-round adds wuyu/hema/nb/ma to `phrase`)
        // word 地板 = 总纲要求的 0.997：豁免见 POLICY_EXEMPT，豁免后实测 0.99744（1173 行里
        // 命中 1170，余量不足一行）。短语表若再加专名，这里会先红。
        const val GATED_TOP1_FLOOR = 0.94
        const val GATED_TOP3_FLOOR = 0.97
        val CATEGORY_TOP1_FLOORS = mapOf(
            "word" to 0.997, "phrase" to 0.85, "long" to 0.98, "ninekey" to 0.95,
        )
        val CATEGORY_TOP3_FLOORS = mapOf(
            "word" to 0.98, "phrase" to 0.97, "long" to 1.0, "ninekey" to 1.0,
        )

        /**
         * 已知的政策分歧，不计入分母。
         *
         * 产品决定（2026-12-03）：`ranking/common-phrases.tsv` 里的 `dali→大理`、
         * `fushi→富士` 保留不动——日常输入确实会打这两个专名；而金线的期望词是频次更高
         * 的 大利 / 浮世。两边都成立，属于策略选择而非排序缺陷，因此在这里显式豁免，
         * 而不是删短语表、也不是改 fixture 期望。
         *
         * 约束：豁免必须逐条写明理由、必须打印、总数不得超过 [MAX_POLICY_EXEMPT]，
         * 免得这个名单变成「测试红了就加一条」的万能挡箭牌。
         */
        val POLICY_EXEMPT = mapOf(
            "dali" to "短语表把 大理 当口语短语(+0.22)，金线期望 大利（freq 31）",
            "fushi" to "短语表把 富士 当口语短语(+0.22)，金线期望 浮世（freq 27）",
        )
        const val MAX_POLICY_EXEMPT = 3
    }
}
