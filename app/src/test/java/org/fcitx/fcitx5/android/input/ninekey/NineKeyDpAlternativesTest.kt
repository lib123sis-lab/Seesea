/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeyAll
import org.fcitx.fcitx5.android.input.candidates.NineKeyFull
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeyTable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P0-1：段级 top-k 组合。用构造表覆盖优先级/去重/beam/预算等行为，再用真实资产核对
 * `today weather` 与 `bushihenlijie` 两个整句场景。
 */
class NineKeyDpAlternativesTest {

    private val todayWeatherDigits = "5468426842674"
    private val bushihenlijieDigits = "2874443654543"

    private fun table(vararg entries: Pair<String, String>): NineKeyTable =
        NineKeyTable.of(entries.asSequence())

    private fun full(vararg lines: String): NineKeyFull = NineKeyFull.parse(lines.asSequence())

    private fun snapshot(
        fullTable: NineKeyFull = NineKeyFull.EMPTY,
        index: NineKeyTable = NineKeyTable.EMPTY,
        abbrev: NineKeyTable = NineKeyTable.EMPTY,
    ): NineKeyLexicon.Snapshot = NineKeyLexicon.Snapshot(
        NineKeyTable.EMPTY, index, NineKeyTable.EMPTY, abbrev, fullTable, NineKeyAll.EMPTY,
    )

    @Test
    fun wholeRunEntrySuppressesLowerScoringDecompositions() {
        val snap = snapshot(
            fullTable = full("5468=锦天|jin'tian"),
            index = table("54" to "今天", "68" to "天气"),
        )
        assertEquals(listOf("锦天"), NineKeyDpAlternatives.sentences("5468", snap))
    }

    @Test
    fun combinesSegmentAlternativesIntoTopThree() {
        val snap = snapshot(
            fullTable = full("54=今天|jin'tian", "68=天气|tian'qi"),
            index = table("54" to "金条", "68" to "后天"),
        )
        val out = NineKeyDpAlternatives.sentences("5468", snap)
        assertEquals("今天天气", out.first())
        assertEquals(3, out.size)
        assertEquals(setOf("今天天气", "今天后天", "金条天气"), out.toSet())
    }

    @Test
    fun deduplicatesTheSameTextFromDifferentSegmentations() {
        val snap = snapshot(
            fullTable = full("54=今天|jin'tian", "68=天气|tian'qi"),
            index = table("5468" to "今天天气"),
        )
        assertEquals(listOf("今天天气"), NineKeyDpAlternatives.sentences("5468", snap))
    }

    @Test
    fun beamOneKeepsOnlyTheBestSentence() {
        val snap = snapshot(
            fullTable = full("54=今天|jin'tian", "68=天气|tian'qi"),
            index = table("54" to "金条", "68" to "后天"),
        )
        assertEquals(listOf("今天天气"), NineKeyDpAlternatives.sentences("5468", snap, beam = 1))
    }

    @Test
    fun limitCapsTheOutput() {
        val snap = snapshot(
            fullTable = full("54=今天|jin'tian", "68=天气|tian'qi"),
            index = table("54" to "金条", "68" to "后天"),
        )
        val out = NineKeyDpAlternatives.sentences("5468", snap, limit = 2)
        assertEquals(2, out.size)
        assertEquals("今天天气", out.first())
    }

    @Test
    fun charSourceCanCoverASingleSyllableCode() {
        val out = NineKeyDpAlternatives.sentences(
            "94264",
            snapshot(),
            charSource = { code -> if (code == "94264") listOf("想") else emptyList() },
        )
        assertEquals(listOf("想"), out)
    }

    @Test
    fun longCharOnlySoupIsRejected() {
        val chars = mapOf("5" to "今", "4" to "天", "6" to "气", "8" to "好")
        val out = NineKeyDpAlternatives.sentences(
            "546842",
            snapshot(),
            charSource = { code -> chars[code]?.let { listOf(it) } ?: emptyList() },
        )
        assertTrue(out.isEmpty())
    }

    @Test
    fun abbrevTableIsUsedWhenTheFullTableMisses() {
        val snap = snapshot(
            abbrev = table("5468" to "今天天气"),
        )
        assertEquals(listOf("今天天气"), NineKeyDpAlternatives.sentences("5468", snap))
    }

    @Test
    fun invalidInputReturnsEmpty() {
        val snap = snapshot(index = table("54" to "今天"))
        assertTrue(NineKeyDpAlternatives.sentences("", snap).isEmpty())
        assertTrue(NineKeyDpAlternatives.sentences("5", snap).isEmpty())
        assertTrue(NineKeyDpAlternatives.sentences("54a", snap).isEmpty())
        assertTrue(NineKeyDpAlternatives.sentences("2".repeat(NineKeyDpAlternatives.MAX_WORD_DIGITS + 1), snap).isEmpty())
        assertTrue(NineKeyDpAlternatives.sentences("5468", null).isEmpty())
    }

    @Test
    fun emptyTablesProduceNothing() {
        assertTrue(NineKeyDpAlternatives.sentences("5468", snapshot()).isEmpty())
    }

    @Test
    fun scratchReuseKeepsResultsStable() {
        val snap = snapshot(
            fullTable = full("54=今天|jin'tian", "68=天气|tian'qi"),
            index = table("54" to "金条", "68" to "后天"),
        )
        val scratch = NineKeyDpSegmenter.ReusableScratch()
        val first = NineKeyDpAlternatives.sentences("5468", snap, scratch = scratch)
        val second = NineKeyDpAlternatives.sentences("5468", snap, scratch = scratch)
        assertEquals(first, second)
        assertEquals("今天天气", first.first())
    }

    @Test
    fun thirteenDigitsStayUnderTheLooseBudget() {
        val snap = snapshot(index = benchmarkTable())
        val chars: (String) -> List<String> = { code ->
            if (code.length == 1) listOf("甲", "乙", "丙") else emptyList()
        }
        repeat(3) { NineKeyDpAlternatives.sentences(todayWeatherDigits, snap, chars) }
        var bestNanos = Long.MAX_VALUE
        repeat(10) {
            val started = System.nanoTime()
            NineKeyDpAlternatives.sentences(todayWeatherDigits, snap, chars)
            bestNanos = minOf(bestNanos, System.nanoTime() - started)
        }
        val millis = bestNanos / 1_000_000.0
        assertTrue("digitAlternatives took ${millis}ms (budget 40ms)", millis < 40.0)
    }

    @Test
    fun realTablesKeepTheWholeRunEntryForTodayWeather() {
        assertEquals(
            listOf("今天天气"),
            NineKeyDpAlternatives.sentences(todayWeatherDigits, realSnapshot, realCharSource),
        )
    }

    @Test
    fun wordScoreBreaksSameCodeTies() {
        val table = NineKeyFull.parse(
            listOf("54543=礼节|li'jie|理解|li'jie").asSequence()
        )
        val snapshot = NineKeyLexicon.Snapshot(
            NineKeyTable.EMPTY, NineKeyTable.EMPTY, NineKeyTable.EMPTY, NineKeyTable.EMPTY,
            table, NineKeyAll.EMPTY,
        )
        val neutral = NineKeyDpAlternatives.sentences("5454354543", snapshot, { emptyList() })
        assertTrue("expected some sentences, got $neutral", neutral.isNotEmpty())
        val scored = NineKeyDpAlternatives.sentences(
            "5454354543", snapshot, { emptyList() },
            wordScore = { word -> if (word == "理解") 5.0 else 0.0 },
        )
        assertTrue("expected 理解 first, got $scored", scored.first().startsWith("理解"))
    }

    @Test
    fun realTablesOfferNotUnderstandAmongTheTopThree() {
        val out = NineKeyDpAlternatives.sentences(bushihenlijieDigits, realSnapshot, realCharSource)
        assertTrue("expected some sentences, got $out", out.isNotEmpty())
        assertTrue("first should start with 不是很, got $out", out.first().startsWith("不是很"))
        // `54543` 里 礼节/理解/李诫 同码同分，展示顺序由 full 表行内顺序决定（礼节 在前）；
        // 这里只断言「给出了同前缀的不同续写」，具体用哪个词交给词表顺序。
        assertTrue("expected at least two continuations, got $out", out.size >= 2)
        assertTrue("expected a 理解/礼节 alternative, got $out", out.any { it.contains("理解") || it.contains("礼节") })
        assertEquals(out.size, out.toSet().size)
        assertTrue(out.size <= NineKeyDpAlternatives.MAX_SENTENCES)
    }

    @Test
    fun realTablesOfferShifouHaoyongAmongTheTopThree() {
        // 用户实测：九键按 shifouhaoyong 曾经只能看到「其根天纵」等 11.2 分切分，看不到
        // 「是否好用」。两种切分总分相同，过去按发现顺序剪枝，先展开的短首段赢；现在同分
        // 优先首段更长的路径（744368 = 是否 6 位 > 74436 = 其根 5 位）。
        val out = NineKeyDpAlternatives.sentences("7443684269664", realSnapshot, realCharSource)
        assertTrue("expected some sentences, got $out", out.isNotEmpty())
        assertTrue("expected 是否好用 among $out", out.any { it.startsWith("是否") && it.contains("好用") })
        assertEquals(out.size, out.toSet().size)
        assertTrue(out.size <= NineKeyDpAlternatives.MAX_SENTENCES)
    }

    @Test
    fun realTablesOfferHaoBaFirst() {
        // 用户实测：`haoba`(42622) 左栏看不到「好吧」，第三个却是「还不明白吧」（hbmbb 的简拼）。
        // full 表 `42622` = 好吧/干吧，index 表同键是 5 字简拼词——整串能读成全拼时，简拼伪词要让位。
        val out = NineKeyDpAlternatives.sentences("42622", realSnapshot, realCharSource)
        assertTrue("expected 好吧 among $out", out.contains("好吧"))
        assertTrue("缩写伪词不该出现: $out", out.none { it.contains("还不明白吧") })
        assertEquals(out.size, out.toSet().size)
        assertTrue(out.size <= NineKeyDpAlternatives.MAX_SENTENCES)
    }

    @Test
    fun realTablesOfferTongXingLian() {
        // `tongxinglian` = 866494645426，full 表有整串条目「同性恋」，不该被四字拼段挤掉。
        val out = NineKeyDpAlternatives.sentences("866494645426", realSnapshot, realCharSource)
        assertTrue("expected 同性恋 among $out", out.contains("同性恋"))
        assertEquals(out.size, out.toSet().size)
        assertTrue(out.size <= NineKeyDpAlternatives.MAX_SENTENCES)
    }

    private fun benchmarkTable(): NineKeyTable {
        val digits = todayWeatherDigits
        val entries = ArrayList<Pair<String, String>>(digits.length * 40 * 4)
        for (start in digits.indices) {
            for (len in 1..minOf(NineKeyDpAlternatives.MAX_WORD_DIGITS, digits.length - start)) {
                val key = digits.substring(start, start + len)
                for (i in 0 until 40) entries += key to "w$i"
            }
        }
        return NineKeyTable.of(entries.asSequence())
    }

    private val assets: File by lazy { assetsDir() }

    private val realSnapshot: NineKeyLexicon.Snapshot by lazy {
        val pinyin = File(assets, "usr/share/fcitx5/pinyin")
        val fullTable = NineKeyFull.parse(File(pinyin, "t9-full.txt").readLines().asSequence())
        val index = loadTable(File(pinyin, "t9-index.txt"))
        NineKeyLexicon.Snapshot(
            NineKeyTable.EMPTY, index, NineKeyTable.EMPTY, NineKeyTable.EMPTY, fullTable, NineKeyAll.EMPTY,
        )
    }

    private val realCharSource: (String) -> List<String> by lazy {
        val byCode = HashMap<String, MutableList<String>>()
        File(assets, "ninekey/t9-chars.tsv").useLines { lines ->
            lines.forEach { line ->
                if (line.startsWith("#")) return@forEach
                val tab = line.indexOf('\t')
                if (tab <= 0) return@forEach
                val code = line.substring(0, tab).trim()
                val char = line.substring(tab + 1).trim()
                if (code.isEmpty() || char.length != 1) return@forEach
                byCode.getOrPut(code) { ArrayList() }.add(char)
            }
        }
        val frozen: Map<String, List<String>> = byCode.mapValues { (_, chars) -> chars.toList() }
        return@lazy { code: String -> frozen[code].orEmpty() }
    }

    // ---- 真机反馈：长整串词压过 3–4 字整串 ------------------------------------------------

    @Test
    fun wholeRunRankPrefersThreeOrFourCharacterWords() {
        assertEquals(0, NineKeyDpAlternatives.wholeRunRank("也是服了"))
        assertEquals(0, NineKeyDpAlternatives.wholeRunRank("大无语"))
        assertEquals(1, NineKeyDpAlternatives.wholeRunRank("无语"))
        assertEquals(2, NineKeyDpAlternatives.wholeRunRank("也是服了吧"))
        assertEquals(3, NineKeyDpAlternatives.wholeRunRank("在干什么呢这是"))
    }

    @Test
    fun shortWholeRunWordsComeBeforeLongerOnes() {
        val snap = snapshot(
            fullTable = full(
                "937443853=也是服了吧|ye'shi'fu'le'ba",
                "937443853=也是服了|ye'shi'fu'le",
            )
        )
        val out = NineKeyDpAlternatives.sentences("937443853", snap)
        assertEquals("也是服了", out.first())
        assertTrue(out.contains("也是服了吧"))
    }

    private fun loadTable(file: File): NineKeyTable {
        val entries = ArrayList<Pair<String, String>>(1024)
        file.useLines { lines ->
            lines.forEach { raw ->
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) return@forEach
                val eq = line.indexOf('=')
                if (eq <= 0) return@forEach
                val digits = line.substring(0, eq)
                if (digits.length < 2 || !digits.all { it in '2'..'9' }) return@forEach
                line.substring(eq + 1).split('|').forEach { word ->
                    if (word.isNotEmpty()) entries.add(digits to word)
                }
            }
        }
        return NineKeyTable.of(entries.asSequence())
    }

    private fun assetsDir(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        repeat(6) {
            val current = dir ?: return@repeat
            val candidate = File(current, "app/src/main/assets")
            if (candidate.isDirectory) return candidate
            dir = current.parentFile
        }
        error("app/src/main/assets not found from ${System.getProperty("user.dir")}")
    }
}
