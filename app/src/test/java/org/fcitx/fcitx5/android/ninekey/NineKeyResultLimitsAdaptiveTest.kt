/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeyRanking
import org.fcitx.fcitx5.android.input.candidates.NineKeyResultLimits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 清单 6：分层配额按输入串长自适应。 */
class NineKeyResultLimitsAdaptiveTest {

    private val singleChars =
        "的一是不了在人有我他这个们中来上大为和国地到以说时要就出会可也你对生能而子那得于着下自之年过发后作里"

    private fun ranked(
        word: String,
        score: Double,
        source: NineKeyRanking.Source = NineKeyRanking.Source.ABBREV,
    ) = NineKeyRanking.Ranked(word = word, code = "", score = score, source = source)

    /** 40 单字 + 40 多字词（非前缀）+ 20 前缀词，全局分数递减。 */
    private fun sample(): List<NineKeyRanking.Ranked> {
        val out = ArrayList<NineKeyRanking.Ranked>()
        var score = 100.0
        repeat(40) { index ->
            out += ranked(singleChars[index].toString(), score)
            score -= 0.2
        }
        repeat(40) { index ->
            out += ranked("双$index", score)
            score -= 0.2
        }
        repeat(20) { index ->
            out += ranked("前缀$index", score, NineKeyRanking.Source.PREFIX)
            score -= 0.2
        }
        return out
    }

    private fun counts(items: List<NineKeyRanking.Ranked>): Triple<Int, Int, Int> {
        val singles = items.count { it.word.length == 1 }
        val prefixes = items.count { it.source == NineKeyRanking.Source.PREFIX }
        val words = items.size - singles - prefixes
        return Triple(singles, words, prefixes)
    }

    @Test
    fun oneDigitKeepsOnlySingleCharacters() {
        val result = NineKeyResultLimits.composeAdaptiveByLength(sample(), 1)
        assertEquals(24, result.size)
        assertTrue(result.all { it.word.length == 1 })
    }

    @Test
    fun twoDigitsSplitsTwelveAndTwelve() {
        val result = NineKeyResultLimits.composeAdaptiveByLength(sample(), 2)
        assertEquals(24, result.size)
        val (singles, words, prefixes) = counts(result)
        assertEquals(12, singles)
        assertEquals(12, words)
        assertEquals(0, prefixes)
    }

    @Test
    fun threeDigitsSplitsSixAndEighteen() {
        val result = NineKeyResultLimits.composeAdaptiveByLength(sample(), 3)
        assertEquals(24, result.size)
        val (singles, words, prefixes) = counts(result)
        assertEquals(6, singles)
        assertEquals(18, words)
        assertEquals(0, prefixes)
    }

    @Test
    fun fourOrMoreDigitsKeepsWordsThenPrefixesAndExactFirst() {
        val input = listOf(ranked("精确词", 200.0, NineKeyRanking.Source.EXACT)) + sample()
        val result = NineKeyResultLimits.composeAdaptiveByLength(input, 4)
        assertEquals(30, result.size)
        assertEquals("精确词", result.first().word)
        val (singles, words, prefixes) = counts(result.drop(1))
        assertEquals(0, singles)
        assertEquals(23, words) // 23 + 精确词 = 24 个词
        assertEquals(6, prefixes)
    }
}
