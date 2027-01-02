/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.pinyin.SyllableCharIndex
import java.io.File
import org.fcitx.fcitx5.android.data.correction.SpellSuggest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * 单音节补字的第二字源：`assets/pinyin/syllable-chars.tsv` 的解析、并集、排名与缓存。
 *
 * 真实资产那几条用例从工作目录读 `app/src/main/assets`（与 `T9AssetExpectationTest` 相同做法），
 * 所以测试不依赖 Android 运行时。
 */
class SingleSyllableCharsTest {

    private fun asset(path: String): File {
        for (root in listOf(File("src/main/assets"), File("app/src/main/assets"))) {
            val file = File(root, path)
            if (file.isFile) return file
        }
        fail("asset not found: $path (cwd=${File(".").absolutePath})")
        throw AssertionError("asset not found: $path")
    }

    private fun shipped(): Map<String, List<String>> =
        asset("pinyin/syllable-chars.tsv").bufferedReader().useLines {
            SyllableCharIndex.parseTable(it)
        }

    @Test
    fun spellingSuggestionsUseTheSameTonelessRowsAsChineseInput() {
        val table = SyllableCharIndex(shipped()).table
        for ((input, expected) in listOf("nii" to "你", "nihaoo" to "好", "yii" to "一", "lvv" to "旅")) {
            val hint = SpellSuggest.suggest(input, lexicon = table).single()
            assertEquals(input.lastIndex, hint.index)
            assertTrue(input, expected in hint.suggestions)
            assertTrue(hint.suggestions.size <= SpellSuggest.MAX_SUGGESTIONS)
        }
        assertTrue(SpellSuggest.suggest("woxiangchifan", lexicon = table).isEmpty())
        assertTrue(SpellSuggest.suggest("nii", enabled = false, lexicon = table).isEmpty())
    }

    private fun legacyReadings(): Map<Char, String> {
        val readings = LinkedHashMap<Char, String>()
        asset("handwriting/pinyin.tsv").bufferedReader().forEachLine { line ->
            val tab = line.indexOf('\t')
            if (tab <= 0) return@forEachLine
            val char = line.substring(0, tab)
            if (char.length != 1) return@forEachLine
            val reading = line.substring(tab + 1).trim()
            if (reading.isNotEmpty()) readings[char[0]] = reading
        }
        return readings
    }

    private fun indexOf(vararg lines: String): SyllableCharIndex =
        SyllableCharIndex(SyllableCharIndex.parseTable(lines.asSequence()))

    @Test
    fun singleLetterPrefixScoresEachUniqueCharacterOnce() {
        val index = indexOf("za\t砸杂匝", "zai\t载再在", "zang\t藏脏赃")
        val reads = mutableMapOf<String, Int>()
        val words = index.prefixChars("z", 3) { word ->
            reads[word] = (reads[word] ?: 0) + 1
            if (word == "在") 2f else 1f
        }
        assertEquals(listOf("在", "砸", "杂"), words)
        assertEquals(9, reads.size)
        assertTrue(reads.values.all { it == 1 })
        assertEquals(words, index.prefixChars("z", 3) { error("Expected cached ranking") })
    }

    @Test
    fun parseTableGroupsCharsAndKeepsFileOrder() {
        val table = SyllableCharIndex.parseTable(sequenceOf("# header", "he\t合和", "hang\t行"))
        assertEquals(listOf("合", "和"), table["he"])
        assertEquals(listOf("行"), table["hang"])
    }

    @Test
    fun parseTableSkipsCommentsBadLinesAndDuplicates() {
        val table = SyllableCharIndex.parseTable(
            sequenceOf("", "#", "he", "he\t", "HE\t和", "he\t合合和x", "he\thé"),
        )
        assertEquals(listOf("合", "和"), table["he"])
        assertFalse(table.containsKey("HE"))
        assertFalse(table.containsKey("he\t"))
        assertTrue(table.values.none { it.isEmpty() })
    }

    @Test
    fun legacyIndexKeepsTheTonelessUKeys() {
        val legacy = SyllableCharIndex.legacyIndex(mapOf('绿' to "lǜ", '女' to "nǚ", '你' to "nǐ"))
        assertEquals(listOf("绿"), legacy["lu"])
        assertEquals(listOf("女"), legacy["nu"])
        assertEquals(listOf("你"), legacy["ni"])
        assertFalse(legacy.containsKey("lv"))
    }

    @Test
    fun normalizeReadingSpellsUmlautWithV() {
        val ascii = String(charArrayOf('h', 'a', 'o'))
        assertSame(ascii, SyllableCharIndex.normalizeReading(ascii))
        assertSame(ascii, RemainderCandidateFilter.normalize(ascii))
        assertEquals("lv", SyllableCharIndex.normalizeReading("lǜ"))
        assertEquals("nv", SyllableCharIndex.normalizeReading("nǚ"))
        assertEquals("lve", SyllableCharIndex.normalizeReading("lüè"))
        assertEquals("hao", SyllableCharIndex.normalizeReading("hǎo"))
        assertEquals("lv", SyllableCharIndex.normalizeReading("LV"))
    }

    @Test
    fun chooseFallsBackOnlyWhenTheAssetTableIsEmpty() {
        val legacy = mapOf("lu" to listOf("绿"))
        val primary = mapOf("lv" to listOf("绿"))
        assertSame(primary, SyllableCharIndex.choose(primary) { error("unnecessary fallback") })
        assertSame(legacy, SyllableCharIndex.choose(emptyMap()) { legacy })
        assertSame(legacy, SyllableCharIndex.choose(null) { legacy })
    }

    @Test
    fun charsAreRankedByWeightAndLimited() {
        val index = indexOf("he\t合和河")
        val ranked = index.chars("he", 2) { ch ->
            when (ch) {
                "河" -> 3f
                "合" -> 2f
                else -> 1f
            }
        }
        assertEquals(listOf("河", "合"), ranked)
        assertEquals(emptyList<String>(), index.chars("he", 0) { 0f })
    }

    @Test
    fun equalWeightsKeepTableOrder() {
        val index = indexOf("he\t合和河")
        assertEquals(listOf("合", "和", "河"), index.chars("he", 3) { 0f })
    }

    /**
     * D-04 回归：旧的 `charsForPrefix` 在攒够 200 个字时 `break`，之后的音节根本没进池子，
     * 于是「按词频取前 6」实际是在一张残缺池子里取。这里把 250 个字按表序铺满、把最高频的字
     * 放在表尾，排名必须把它提到第一位。
     */
    @Test
    fun prefixRankingSortsTheWholePoolNotTheFirstTwoHundred() {
        val table = LinkedHashMap<String, List<String>>()
        for (i in 0 until 250) {
            val reading = "h" + ('a' + i / 26) + ('a' + i % 26)
            table[reading] = listOf(('\u4e00' + i).toString())
        }
        table["he"] = listOf("\u548c")
        val index = SyllableCharIndex(table)
        val ranked = index.prefixChars("h", 6) { ch -> if (ch == "\u548c") 9f else 0f }
        assertEquals("表尾的高频字必须排第一：$ranked", "\u548c", ranked.first())
        assertEquals(6, ranked.size)
    }

    @Test
    fun prefixRankingHonoursTheLimitAndIsCached() {
        val index = indexOf("he\t合和河", "hang\t行", "zhi\t之")
        assertEquals(listOf("合"), index.prefixChars("he", 1) { 0f })
        assertEquals(emptyList<String>(), index.prefixChars("he", 0) { 0f })
        assertEquals(emptyList<String>(), index.prefixChars("", 3) { 0f })
        assertEquals(emptyList<String>(), index.prefixChars("q", 3) { 0f })
        var calls = 0
        val weight: (String) -> Float = { calls++; 0f }
        index.prefixChars("h", 4, weight)
        val afterFirst = calls
        index.prefixChars("h", 4, weight)
        assertEquals("第二次必须命中缓存", afterFirst, calls)
        assertTrue(index.cacheHits >= 1)
    }

    /** 真实资产：`h` 前缀池远大于 200 个字，旧截断一定会漏字。 */
    @Test
    fun shippedPrefixPoolForHIsMuchLargerThanTheOldCutoff() {
        val index = SyllableCharIndex(shipped())
        var pool = 0
        for (key in index.keys()) if (key.startsWith("h")) pool += index.all(key).size
        assertTrue("h 前缀池只有 $pool 个字，200 条截断会丢字", pool > 200)
        val top = index.prefixChars("h", 6) { 0f }
        assertEquals(6, top.size)
        assertEquals("前 6 个必须互不相同", 6, top.toSet().size)
    }

    @Test
    fun repeatedQueriesHitTheCache() {
        val index = indexOf("he\t合和")
        var calls = 0
        val weight: (String) -> Float = { calls++; 0f }
        index.chars("he", 2, weight)
        val afterFirst = calls
        index.chars("he", 2, weight)
        assertEquals(afterFirst, calls)
        assertEquals(1, index.cacheHits)
    }

    @Test
    fun cacheEvictsTheOldestEntriesBeyondSixtyFour() {
        val table = LinkedHashMap<String, List<String>>()
        for (i in 0 until 70) table["k" + ('a' + i / 26) + ('a' + i % 26)] = listOf("字")
        val index = SyllableCharIndex(table)
        for (key in table.keys) index.chars(key, 1) { 0f }
        assertEquals(SyllableCharIndex.CACHE_SIZE, index.cachedCount())
    }

    @Test
    fun unknownOrEmptyQueriesStayEmpty() {
        val index = indexOf("he\t合和")
        assertEquals(emptyList<String>(), index.chars("", 8) { 0f })
        assertEquals(emptyList<String>(), index.chars("zzz", 8) { 0f })
        assertFalse(index.hasReading("zzz"))
        assertTrue(index.hasReading("he"))
    }

    @Test
    fun shippedAssetCoversEveryLegacyReading() {
        val table = shipped()
        val legacy = SyllableCharIndex.legacyIndex(legacyReadings())
        var checked = 0
        for ((syllable, chars) in legacy) {
            val row = table[syllable]
            assertTrue("asset lacks syllable $syllable", row != null)
            for (char in chars) {
                assertTrue("$syllable lacks $char", row!!.contains(char))
                checked++
            }
        }
        assertTrue("expected full legacy coverage, checked $checked", checked > 15_000)
    }

    @Test
    fun shippedAssetAnswersCommonSyllables() {
        val index = SyllableCharIndex(shipped())
        val he = index.chars("he", 24) { 0f }
        assertTrue("he=$he", he.containsAll(listOf("和", "河", "何", "合")))
        assertTrue(index.chars("hang", 24) { 0f }.contains("行"))
        assertTrue(index.chars("kuai", 24) { 0f }.contains("会"))
        assertTrue(index.chars("de", 8) { 0f }.contains("的"))
    }

    @Test
    fun shippedAssetKeepsUmlautSyllablesOnTheirOwnKeys() {
        val index = SyllableCharIndex(shipped())
        assertTrue(index.hasReading("lv"))
        assertTrue(index.hasReading("lu"))
        assertTrue(index.hasReading("nv"))
        assertTrue(index.chars("nv", 16) { 0f }.contains("女"))
        assertTrue(index.chars("lv", 16) { 0f }.contains("绿"))
        assertTrue(index.chars("lu", 16) { 0f }.contains("路"))
        assertEquals(emptyList<String>(), index.chars("v", 8) { 0f })
    }
}
