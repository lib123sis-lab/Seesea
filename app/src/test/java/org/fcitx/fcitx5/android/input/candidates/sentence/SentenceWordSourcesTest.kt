/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.sentence

import org.fcitx.fcitx5.android.input.candidates.NineKeyFull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P0-2: the sentence path's extra word sources are pure Kotlin; these cases pin the merge order,
 * the whole-run filter and the lattice lookup adapter, without touching Android or the tables.
 */
class SentenceWordSourcesTest {
    @Test fun longPairsRespectActualJoinAndPreferCompleteDestination() {
        val tails = listOf("上坂", "上班", "上半")
        val tags = mapOf("上班" to "v")
        fun pairs(fallback: Boolean) = SentenceWordSources.longPairs(
            listOf("我想去"), tails, fallback, tags::get) { _, _ -> false }
        assertEquals(listOf("我想去上班"), pairs(true))
        assertTrue(pairs(false).isEmpty())
        assertEquals(listOf("我想吃苹果"), SentenceWordSources.longPairs(
            listOf("我想", "我向", "我乡"), listOf("吃苹果"), true, tags::get) { _, _ -> false })
        assertEquals(listOf("我先去北京"), SentenceWordSources.longPairs(
            listOf("我想去", "我先去"), listOf("北京", "背景"), false, tags::get
        ) { left, right -> left == "我先去" && right == "北京" })
    }


    private val zhongguodianxin = listOf("zhong", "guo", "dian", "xin")
    private val nihao = listOf("ni", "hao")

    @Test
    fun lettersAndDigitsAreTheRunKeys() {
        assertEquals("nihao", SentenceWordSources.lettersOf(listOf("Ni", " Hao ")))
        assertEquals("64426", SentenceWordSources.digitCodeOf(nihao))
        assertEquals("946644863426946", SentenceWordSources.digitCodeOf(zhongguodianxin))
        assertNull(SentenceWordSources.digitCodeOf(listOf("ni", "!")))
        assertNull(SentenceWordSources.digitCodeOf(emptyList()))
    }

    @Test
    fun wholeRunWordsComeFromTheTableFirst() {
        val words = SentenceWordSources.extraWords(
            syllables = zhongguodianxin,
            tableWords = { code ->
                assertEquals("946644863426946", code)
                listOf("中国电信")
            },
        )
        assertEquals(listOf("中国电信"), words)
    }

    @Test
    fun tableThenHotwordThenLearningAndDuplicatesKeepTheFirst() {
        val words = SentenceWordSources.extraWords(
            syllables = zhongguodianxin,
            tableWords = { listOf("中国电信", "中国电信") },
            hotwordWords = { listOf("中国电信", "中国") },
            learningWords = { listOf("中国电信", "中国") },
        )
        // 整句 chip 必须覆盖整个音节串：中文 2 字不覆盖 4 音节，因此只留 中国电信。
        assertEquals(listOf("中国电信"), words)
    }

    @Test
    fun wrongLengthOrNonCjkWordsAreRejected() {
        val words = SentenceWordSources.extraWords(
            syllables = nihao,
            hotwordWords = { listOf("微信支付", "hi", "1234", "你好") },
            learningWords = { listOf("您好") },
        )
        assertEquals(listOf("你好", "您好"), words)
    }

    @Test
    fun throwsInOneSourceDoNotLoseTheOthers() {
        val words = SentenceWordSources.extraWords(
            syllables = nihao,
            tableWords = { error("table boom") },
            hotwordWords = { error("hotword boom") },
            learningWords = { listOf("你好") },
        )
        assertEquals(listOf("你好"), words)
    }

    @Test
    fun guardingSyllableCountAndLimit() {
        assertTrue(SentenceWordSources.extraWords(listOf("ni"), hotwordWords = { listOf("你") }).isEmpty())
        assertTrue(
            SentenceWordSources.extraWords(
                listOf("a", "b", "c", "d", "e", "f", "g"),
                hotwordWords = { listOf("甲乙丙丁戊己庚") },
            ).isEmpty()
        )
        assertTrue(
            SentenceWordSources.extraWords(nihao, limit = 0, hotwordWords = { listOf("你好") }).isEmpty()
        )
        assertEquals(
            listOf("你好"),
            SentenceWordSources.extraWords(nihao, limit = 1, hotwordWords = { listOf("你好", "您好") })
        )
    }

    @Test
    fun totalResultIsCappedAtSixtyFour() {
        fun cjk(index: Int) = String(Character.toChars(0x4E00 + index))
        val many = (0 until 200).map { cjk(it) + cjk(it + 1) + cjk(it + 2) + cjk(it + 3) }
        val words = SentenceWordSources.extraWords(
            syllables = zhongguodianxin,
            limit = 200,
            tableWords = { many },
        )
        assertEquals(SentenceWordSources.MAX_EXTRA_WORDS, words.size)
    }

    @Test
    fun latticeLookupScoresTableHotwordLearningInOrder() {
        val lookup = SentenceWordSources.latticeLookup(
            tableWords = { listOf("你好") },
            hotwordWords = { listOf("拟好") },
            learningWords = { listOf("尼号") },
        )
        assertEquals(
            listOf("你好" to 1.0, "拟好" to 0.9, "尼号" to 0.8),
            lookup("ni'hao")
        )
    }

    @Test
    fun latticeLookupDeduplicatesAcrossSources() {
        val lookup = SentenceWordSources.latticeLookup(
            tableWords = { listOf("你好") },
            hotwordWords = { listOf("你好") },
            learningWords = { listOf("你好") },
        )
        assertEquals(listOf("你好" to 1.0), lookup("ni'hao"))
    }

    @Test
    fun singleSyllableLookupUsesSingleCharacters() {
        val lookup = SentenceWordSources.latticeLookup(
            singleCharWords = { digits -> if (digits == "64") listOf("你") else emptyList() },
            tableWords = { listOf("你好") },
        )
        assertEquals(listOf("你" to 1.0), lookup("ni"))
    }

    @Test
    fun latticeLookupRejectsBadOrTooLongRuns() {
        val lookup = SentenceWordSources.latticeLookup(tableWords = { listOf("你好") })
        assertTrue(lookup("").isEmpty())
        assertTrue(lookup("ni'hao'ma'le'ma").isEmpty())
        assertTrue(lookup("ni'!").isEmpty())
    }

    @Test
    fun completePinyinExcludesOtherReadingsWithTheSameDigits() {
        // t9-full: 946422=应把|ying'ba|行吧|xing'ba; the run xingba must surface 行吧 first.
        val entries = { digits: String ->
            if (digits == "946422") {
                listOf("应把" to "ying'ba", "行吧" to "xing'ba")
            } else {
                emptyList()
            }
        }
        val words = SentenceWordSources.extraWords(
            syllables = listOf("xing", "ba"),
            limit = 8,
            tableEntries = entries,
        )
        assertEquals(listOf("行吧"), words)
    }

    @Test
    fun completePinyinChecksTheEntireBucketBeforeSelectingWords() {
        val distractors = (0 until SentenceWordSources.MAX_PER_SOURCE)
            .joinToString("|") { position -> "${('一' + position)}把|ying'ba" }
        val full = NineKeyFull.parse(sequenceOf("946422=$distractors|行吧|xing'ba"))
        val words = SentenceWordSources.extraWords(
            syllables = listOf("xing", "ba"),
            limit = 1,
            tableEntries = full::exactEntries,
        )
        assertEquals(listOf("行吧"), words)
    }

    @Test
    fun twoPartCompositionUsesExactPinyinHalves() {
        val entries = { digits: String ->
            if (digits == "946422") {
                listOf("应把" to "ying'ba", "行吧" to "xing'ba")
            } else {
                emptyList()
            }
        }
        val words = SentenceWordSources.extraWords(
            syllables = listOf("xing", "ba", "xing", "ba"),
            limit = 8,
            tableEntries = entries,
        )
        assertEquals("行吧行吧", words.first())
        assertEquals(listOf("行吧行吧"), words)
    }

    @Test
    fun learningDuplicatesDoNotRepeat() {
        val words = SentenceWordSources.extraWords(
            syllables = listOf("xing", "ba"),
            limit = 8,
            tableEntries = { listOf("行吧" to "xing'ba") },
            learningWords = { listOf("行吧", "星爸") },
        )
        assertEquals(listOf("行吧", "星爸"), words)
    }

    @Test
    fun canCollectCombinationsSeparatelyFromKnownWholePhrases() {
        val combinations = mutableListOf<String>()
        val words = SentenceWordSources.extraWords(
            syllables = listOf("xing", "ba", "xing", "ba"),
            tableEntries = { digits ->
                if (digits == "946422") listOf("行吧" to "xing'ba", "星爸" to "xing'ba")
                else emptyList()
            },
            learningWords = { listOf("行吧行吧") },
            collectCombination = { combinations.add(it) },
        )
        assertEquals(listOf("行吧行吧"), words)
        assertEquals(listOf("行吧星爸", "星爸行吧", "星爸星爸"), combinations)
    }
}
