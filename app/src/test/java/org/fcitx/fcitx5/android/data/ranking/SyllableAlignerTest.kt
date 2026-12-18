/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.ranking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Item B: the syllable alignment used to stop `hangzhou` from ranking `含` first.
 *
 * Every case injects a tiny reading table, so the tests never touch the handwriting asset or the
 * Android context the shipping [SyllableAligner.HANDWRITING] source would need.
 */
class SyllableAlignerTest {

    private val readings: Map<Char, List<String>> = mapOf(
        '杭' to listOf("háng"),
        '州' to listOf("zhōu"),
        '含' to listOf("hán"),
        '装' to listOf("zhuāng"),
        '庄' to listOf("zhuāng"),
        '西' to listOf("xī"),
        '湖' to listOf("hú"),
        '葫' to listOf("hú"),
        '银' to listOf("yín"),
        '行' to listOf("xíng", "háng"),
        '女' to listOf("nǚ"),
        '安' to listOf("ān"),
        '人' to listOf("rén"),
    )

    private val source = SyllableAligner.ReadingSource { char -> readings[char] }

    private fun penalty(input: String, word: String): Double =
        SyllableAligner.alignmentPenalty(input, word, source)

    @Test
    fun hangzhouAlignsWithHangzhouButNotWithHan() {
        assertEquals(SyllableAligner.ALIGNED, penalty("hangzhou", "杭州"), 0.0)
        assertEquals(SyllableAligner.MISALIGNED, penalty("hangzhou", "含"), 0.0)
    }

    @Test
    fun zhuangAlignsWithZhuang() {
        assertEquals(SyllableAligner.ALIGNED, penalty("zhuang", "装"), 0.0)
        assertEquals(SyllableAligner.ALIGNED, penalty("zhuang", "庄"), 0.0)
    }

    @Test
    fun fuzzyFinalsAndInitialsAreAccepted() {
        // an/ang is a fuzzy final pair; z/zh a fuzzy initial pair.
        assertEquals(SyllableAligner.ALIGNED, penalty("hanzhou", "杭州"), 0.0)
        assertEquals(SyllableAligner.ALIGNED, penalty("hangzou", "杭州"), 0.0)
        assertEquals(SyllableAligner.ALIGNED, penalty("hangzhou", "杭州"), 0.0)
    }

    @Test
    fun differentInitialsAreMisaligned() {
        assertEquals(SyllableAligner.MISALIGNED, penalty("bangzhou", "杭州"), 0.0)
    }

    @Test
    fun unknownReadingIsReportedSeparately() {
        assertEquals(SyllableAligner.UNKNOWN_READING, penalty("xinhang", "鑫杭"), 0.0)
        assertEquals(SyllableAligner.UNKNOWN_READING, penalty("hangzhou", "杭鑫"), 0.0)
    }

    @Test
    fun separatorsAreIgnored() {
        assertEquals(SyllableAligner.ALIGNED, penalty("hang'zhou", "杭州"), 0.0)
        assertEquals(SyllableAligner.ALIGNED, penalty("hang zhou", "杭州"), 0.0)
        assertEquals(SyllableAligner.ALIGNED, penalty("hang|zhou", "杭州"), 0.0)
    }

    @Test
    fun polyphonicCharactersUseWhicheverReadingFits() {
        assertEquals(SyllableAligner.ALIGNED, penalty("yinhang", "银行"), 0.0)
        assertEquals(SyllableAligner.ALIGNED, penalty("yinxing", "银行"), 0.0)
        assertEquals(SyllableAligner.MISALIGNED, penalty("yinhang", "银湖"), 0.0)
    }

    @Test
    fun nonLetterInputHasNoSignal() {
        assertEquals(SyllableAligner.UNKNOWN_READING, penalty("hang123", "杭州"), 0.0)
        assertEquals(SyllableAligner.UNKNOWN_READING, penalty("", "杭州"), 0.0)
        assertEquals(SyllableAligner.UNKNOWN_READING, penalty("hangzhou", ""), 0.0)
    }

    @Test
    fun alignmentReportsTheMatchedSyllables() {
        val alignment = SyllableAligner.align("hangzhou", "杭州", source)
        assertTrue(alignment.isAligned)
        assertEquals(listOf("hang", "zhou"), alignment.syllables)
    }

    @Test
    fun umlautIsInterchangeable() {
        assertEquals(SyllableAligner.ALIGNED, penalty("nv", "女"), 0.0)
        assertEquals(SyllableAligner.ALIGNED, penalty("nü", "女"), 0.0)
        assertEquals(SyllableAligner.ALIGNED, penalty("nu", "女"), 0.0)
    }

    @Test
    fun wordThatOnlyCoversPartOfTheRunIsMisaligned() {
        assertEquals(SyllableAligner.MISALIGNED, penalty("hangzhou", "杭"), 0.0)
        // 杭州西 covers 4 + 4 + 2 = 10 letters, more than the 8 typed ones.
        assertEquals(SyllableAligner.MISALIGNED, penalty("hangzhou", "杭州西"), 0.0)
    }

    @Test
    fun twoSyllableWordSplitsTheRunCorrectly() {
        assertEquals(SyllableAligner.ALIGNED, penalty("xian", "西安"), 0.0)
        assertEquals(listOf("xi", "an"), SyllableAligner.align("xian", "西安", source).syllables)
    }

    @Test
    fun matchesIsTheBooleanViewOfThePenalty() {
        assertTrue(SyllableAligner.matches("hangzhou", "杭州", source))
        assertFalse(SyllableAligner.matches("hangzhou", "含", source))
    }

    @Test
    fun alignmentReportsTheFuzzyPairsItCrossed() {
        assertTrue(SyllableAligner.align("hangzhou", "杭州", source).fuzzyPairs.isEmpty())
        assertEquals(
            listOf(FuzzyPair.FINAL_AN_ANG),
            SyllableAligner.align("hanzhou", "杭州", source).fuzzyPairs,
        )
        assertEquals(
            listOf(FuzzyPair.INITIAL_ZH_Z),
            SyllableAligner.align("hangzou", "杭州", source).fuzzyPairs,
        )
    }

    @Test
    fun learnedFuzzyWeightShrinksThePenalty() {
        val pair = FuzzyPair.FINAL_AN_ANG.key
        val unlearned = SyllableAligner.alignmentPenalty("hanzhou", "杭州", source) { 0.0 }
        val half = SyllableAligner.alignmentPenalty("hanzhou", "杭州", source) { 0.5 }
        val learned = SyllableAligner.alignmentPenalty("hanzhou", "杭州", source) {
            if (it == pair) 1.0 else 0.0
        }
        assertEquals(-SyllableAligner.FUZZY_PENALTY, unlearned, 1e-9)
        assertEquals(-SyllableAligner.FUZZY_PENALTY / 2.0, half, 1e-9)
        assertEquals(SyllableAligner.ALIGNED, learned, 0.0)
        // Exact typing is still the best possible alignment.
        assertEquals(
            SyllableAligner.ALIGNED,
            SyllableAligner.alignmentPenalty("hangzhou", "杭州", source) { 0.0 },
            0.0,
        )
    }

    @Test
    fun fuzzyWeightNeverTurnsAMismatchIntoAMatch() {
        val maxed = SyllableAligner.alignmentPenalty("bangzhou", "杭州", source) { 1.0 }
        assertEquals(SyllableAligner.MISALIGNED, maxed, 0.0)
        assertFalse(SyllableAligner.align("hanzhou", "含", source) { 1.0 }.isAligned)
    }

    @Test
    fun fuzzyAlignmentStillCountsAsAligned() {
        val alignment = SyllableAligner.align("hanzhou", "杭州", source) { 0.0 }
        assertTrue(alignment.isAligned)
        assertEquals(listOf("hang", "zhou"), alignment.syllables)
    }
}
