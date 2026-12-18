/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.lm.BigramScorer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B1: the previous committed word may nudge the nine-key ranking, but only mildly (<= +20%) and
 * never above an exact-code candidate. A missing model, an unknown previous word, or an empty
 * candidate list must keep the ranking untouched so the degraded path is identical to the old one.
 */
class NineKeyRankingContextTest {

    private class FakeScorer(
        private val ids: Map<String, Int>,
        private val pairs: Map<Pair<Int, Int>, Float>,
    ) : BigramScorer {
        override fun id(word: String): Int = ids[word] ?: -1
        override fun unigram(id: Int): Float = 0f
        override fun normalizedBigram(prev: Int, next: Int): Float = pairs[prev to next] ?: 0f
    }

    @After
    fun tearDown() {
        NineKeyRanking.installBigramScorer(null)
    }

    private fun ranked(word: String, score: Double, source: NineKeyRanking.Source) =
        NineKeyRanking.Ranked(word = word, code = "11", score = score, source = source)

    @Test
    fun withoutScorerOrderingIsUnchanged() {
        val input = listOf(
            ranked("我们", 3.0, NineKeyRanking.Source.EXACT),
            ranked("你们", 2.0, NineKeyRanking.Source.EXACT)
        )
        assertEquals(input, NineKeyRanking.rerankWithContext("你好", input))
    }

    @Test
    fun unknownPreviousWordKeepsOrdering() {
        NineKeyRanking.installBigramScorer(
            FakeScorer(mapOf("我们" to 1, "你们" to 2), mapOf((1 to 2) to 5f))
        )
        val input = listOf(
            ranked("我们", 3.0, NineKeyRanking.Source.EXACT),
            ranked("你们", 2.0, NineKeyRanking.Source.EXACT)
        )
        assertEquals(input, NineKeyRanking.rerankWithContext("陌生人", input))
    }

    @Test
    fun bigramBoostCanLiftButNotPastExactCandidate() {
        NineKeyRanking.installBigramScorer(
            FakeScorer(
                ids = mapOf("的" to 1, "得到" to 2, "的确" to 3),
                pairs = mapOf((1 to 2) to 100f, (1 to 3) to 0.1f)
            )
        )
        val exact = ranked("的", 10.0, NineKeyRanking.Source.EXACT)
        val prefixA = ranked("得到", 9.9, NineKeyRanking.Source.PREFIX)
        val prefixB = ranked("的确", 1.0, NineKeyRanking.Source.PREFIX)
        val reranked = NineKeyRanking.rerankWithContext("的", listOf(prefixB, exact, prefixA))
        // 精确码永远第一；被 bigram 抬升的前缀候选不得越过精确分。
        assertEquals("的", reranked.first().word)
        assertEquals("得到", reranked[1].word)
        assertTrue(reranked[1].score < exact.score)
        assertEquals(3, reranked.size)
    }

    @Test
    fun emptyCandidatesStayEmpty() {
        NineKeyRanking.installBigramScorer(FakeScorer(emptyMap(), emptyMap()))
        assertEquals(emptyList<NineKeyRanking.Ranked>(), NineKeyRanking.rerankWithContext("的", emptyList()))
    }

    /**
     * S3: the `zh_CN.lm.predict` list is a second context signal. It must work even when the
     * bigram model is missing (JVM tests and fresh installs), lift the predicted word by rank,
     * and still never push a prefix candidate above an exact one.
     */
    @Test
    fun predictionListLiftsCandidatesWithoutABigramModel() {
        val exact = ranked("想", 10.0, NineKeyRanking.Source.EXACT)
        val prefixA = ranked("哭", 2.0, NineKeyRanking.Source.PREFIX)
        val prefixB = ranked("库", 1.9, NineKeyRanking.Source.PREFIX)
        val reranked = NineKeyRanking.rerankWithContext(
            prevWord = "想",
            candidates = listOf(exact, prefixB, prefixA),
            predictions = listOf("哭")
        )
        assertEquals("想", reranked.first().word)
        assertEquals("哭", reranked[1].word)
        assertTrue(reranked[1].score > prefixB.score)
        assertTrue(reranked[1].score < exact.score)
    }

    @Test
    fun emptyPredictionListKeepsLegacyBehaviour() {
        val input = listOf(
            ranked("我们", 3.0, NineKeyRanking.Source.EXACT),
            ranked("你们", 2.0, NineKeyRanking.Source.EXACT)
        )
        assertEquals(input, NineKeyRanking.rerankWithContext("你们", input, emptyList()))
    }
}
