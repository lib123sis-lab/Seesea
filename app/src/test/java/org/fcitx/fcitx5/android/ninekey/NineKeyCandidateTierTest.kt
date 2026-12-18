/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeyRanking
import org.fcitx.fcitx5.android.input.candidates.NineKeyResultLimits
import org.fcitx.fcitx5.android.input.candidates.NineKeyResultLimits.CandidateTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** 清单 4：候选分层（精确/常用/前缀/简拼/单字/英文/表情）+ 连续段分组。 */
class NineKeyCandidateTierTest {

    private fun ranked(
        word: String,
        score: Double,
        source: NineKeyRanking.Source,
    ) = NineKeyRanking.Ranked(word = word, code = "", score = score, source = source)

    @Test
    fun classifyUsesSourceThenWordShape() {
        assertEquals(CandidateTier.EXACT, NineKeyResultLimits.classify("好", NineKeyRanking.Source.EXACT))
        assertEquals(CandidateTier.PREFIX, NineKeyResultLimits.classify("你好", NineKeyRanking.Source.PREFIX))
        assertEquals(CandidateTier.SHORTHAND, NineKeyResultLimits.classify("你好", NineKeyRanking.Source.ABBREV))
        assertEquals(CandidateTier.SINGLE, NineKeyResultLimits.classify("好", NineKeyRanking.Source.FUZZY))
        assertEquals(CandidateTier.ENGLISH, NineKeyResultLimits.classify("hello", NineKeyRanking.Source.ABBREV))
        assertEquals(CandidateTier.EMOJI, NineKeyResultLimits.classify("😀", NineKeyRanking.Source.ABBREV))
    }

    @Test
    fun formatsLastMovesEmojiAndAsciiBehindTheWords() {
        val words = listOf("你好", "hello", "你们", "😀", "你好吗")
        val layered = NineKeyResultLimits.formatsLast(words)
        assertEquals(listOf("你好", "你们", "你好吗", "hello", "😀"), layered)
    }

    @Test
    fun formatsLastKeepsChineseOrderUntouched() {
        val words = listOf("你好", "你", "你们", "南宁")
        assertSame(words, NineKeyResultLimits.formatsLast(words))
    }

    @Test
    fun formatsLastDoesNotBreakShortInputs() {
        val single = listOf("hello")
        assertSame(single, NineKeyResultLimits.formatsLast(single))
        assertEquals(0, NineKeyResultLimits.formatsLast(emptyList()).size)
    }

    @Test
    fun formatCandidatesNeverTakeMoreThanReservedSlots() {
        val formats = listOf(
            ranked("hello", 100.0, NineKeyRanking.Source.ABBREV),
            ranked("world", 99.0, NineKeyRanking.Source.ABBREV),
            ranked("😀", 98.0, NineKeyRanking.Source.ABBREV),
            ranked("😁", 97.0, NineKeyRanking.Source.ABBREV),
        )
        val words = (1..40).map { ranked("词$it", 90.0 - it, NineKeyRanking.Source.ABBREV) }
        val composed = NineKeyResultLimits.composeAdaptiveWords(formats + words, 4)

        val kept = composed.filter { it == "hello" || it == "world" || it == "😀" || it == "😁" }
        assertEquals(NineKeyResultLimits.FORMAT_SLOTS, kept.size)
        // 名额被格式候选挤掉的空位由中文词补满。
        assertEquals(NineKeyResultLimits.quotasForDigits(4).total, composed.size)
    }

    @Test
    fun formatOnlyPoolsStillFillTheStrip() {
        // review 抓到的边界：如果整池几乎全是格式候选，格式上限 + "回填时跳过格式"会把候选条
        // 缩到 2 条。宁可少整洁，也不能把候选条缩短。
        val formats = listOf(
            ranked("hello", 100.0, NineKeyRanking.Source.ABBREV),
            ranked("world", 99.0, NineKeyRanking.Source.ABBREV),
            ranked("😀", 98.0, NineKeyRanking.Source.ABBREV),
            ranked("😁", 97.0, NineKeyRanking.Source.ABBREV),
            ranked("😄", 96.0, NineKeyRanking.Source.ABBREV),
        )
        val composed = NineKeyResultLimits.composeAdaptiveWords(formats, 4)
        assertEquals(formats.size, composed.size)
        // 稳定顺序不变：只有占位与否的区别。
        assertEquals(formats.map { it.word }, composed)
    }

    @Test
    fun withoutFormatsTheQuotaFillsUpExactlyLikeBefore() {
        val words = (1..40).map { ranked("词$it", 90.0 - it, NineKeyRanking.Source.ABBREV) }
        val composed = NineKeyResultLimits.composeAdaptiveWords(words, 4)
        assertEquals(NineKeyResultLimits.quotasForDigits(4).total, composed.size)
        assertEquals("词1", composed.first())
    }
}
