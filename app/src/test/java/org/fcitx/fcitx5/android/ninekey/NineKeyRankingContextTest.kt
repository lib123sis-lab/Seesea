/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeyRanking
import org.fcitx.fcitx5.android.data.lm.BigramScorer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** 清单 1：九键上下文 bigram rerank（前一词 → 当前候选，乘法、封顶 +20%）。 */
class NineKeyRankingContextTest {

    private class FakeScorer(
        private val ids: Map<String, Int>,
        private val bigrams: Map<Pair<Int, Int>, Float>,
    ) : BigramScorer {
        override fun id(word: String): Int = ids[word] ?: -1
        override fun unigram(id: Int): Float = 0f
        override fun normalizedBigram(prev: Int, next: Int): Float =
            bigrams[prev to next] ?: 0f
    }

    private fun ranked(word: String, score: Double, source: NineKeyRanking.Source) =
        NineKeyRanking.Ranked(word = word, code = "", score = score, source = source)

    @After
    fun tearDown() {
        NineKeyRanking.installBigramScorer(null)
        NineKeyRanking.installPairBonus(null)
    }

    @Test
    fun committedPairBonusLiftsItsCandidateOnNearTie() {
        NineKeyRanking.installPairBonus { prev, word ->
            if (prev == "上一词" && word == "乙") 0.4 else 0.0
        }
        val input = listOf(
            ranked("甲", 1.00, NineKeyRanking.Source.EXACT),
            ranked("乙", 0.90, NineKeyRanking.Source.EXACT),
        )
        val out = NineKeyRanking.rerankWithContext("上一词", input)
        assertEquals(listOf("乙", "甲"), out.map { it.word })
    }

    @Test
    fun pairBonusWithoutObservationsKeepsTheOrder() {
        NineKeyRanking.installPairBonus { _, _ -> 0.0 }
        val input = listOf(
            ranked("甲", 1.00, NineKeyRanking.Source.EXACT),
            ranked("乙", 0.90, NineKeyRanking.Source.EXACT),
        )
        assertEquals(listOf("甲", "乙"), NineKeyRanking.rerankWithContext("上一词", input).map { it.word })
    }

    @Test
    fun contextBoostLiftsPrefixOverAnotherPrefixButNotExact() {
        val scorer = FakeScorer(
            ids = mapOf("上一词" to 0, "甲" to 1, "乙" to 2, "丙" to 3),
            bigrams = mapOf((0 to 2) to 6.0f),
        )
        NineKeyRanking.installBigramScorer(scorer)
        val input = listOf(
            ranked("精确", 2.0, NineKeyRanking.Source.EXACT),
            ranked("甲", 1.1, NineKeyRanking.Source.PREFIX),
            ranked("乙", 1.0, NineKeyRanking.Source.PREFIX),
            ranked("丙", 0.9, NineKeyRanking.Source.PREFIX),
        )
        val result = NineKeyRanking.rerankWithContext("上一词", input)

        // 甲 领先乙 0.1，乙 的 bigram 加成封顶 1.2 后应反超甲，但精确词仍第一。
        assertEquals("精确", result.first().word)
        assertEquals(setOf("甲", "乙", "丙"), result.drop(1).map { it.word }.toSet())
        assertTrue(result[1].word == "乙")
        assertEquals(1.2, result[1].score, 1e-9)
    }

    @Test
    fun nonExactBoostNeverPassesTheExactCeiling() {
        val scorer = FakeScorer(
            ids = mapOf("上一词" to 0, "只词" to 1, "精确" to 2),
            bigrams = mapOf((0 to 1) to 50.0f),
        )
        NineKeyRanking.installBigramScorer(scorer)
        val input = listOf(
            ranked("精确", 1.0, NineKeyRanking.Source.EXACT),
            ranked("只词", 0.99, NineKeyRanking.Source.PREFIX),
        )
        val result = NineKeyRanking.rerankWithContext("上一词", input)
        assertEquals("精确", result.first().word)
        assertTrue(result[1].score < 1.0)
    }

    @Test
    fun noContextOrMissingModelReturnsInputUntouched() {
        val scorer = FakeScorer(ids = mapOf("上一词" to 0, "甲" to 1), bigrams = mapOf((0 to 1) to 3f))
        val input = listOf(ranked("甲", 1.0, NineKeyRanking.Source.EXACT))

        // 未安装模型：完全 no-op。
        NineKeyRanking.installBigramScorer(null)
        assertSame(input, NineKeyRanking.rerankWithContext("上一词", input))

        // 有模型但没有上文：no-op。
        NineKeyRanking.installBigramScorer(scorer)
        assertSame(input, NineKeyRanking.rerankWithContext(null, input))
        assertSame(input, NineKeyRanking.rerankWithContext("  ", input))
    }
}
