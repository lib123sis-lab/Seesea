/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.ranking.ContextScorer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 二.1: the nine-key candidate strip reads the previous committed word and mildly reorders the
 * *final* candidate list through [ContextScorer.rerankWords] (the same scorer the 26-key strip
 * uses). The wrapper [NineKeyRanking.rerankWordsWithContext] must stay a pure permutation: no
 * candidate is ever added or removed, and every degraded path (no scorer, disabled, blank
 * context, unknown word, throwing or NaN-producing model) returns the very same list object so
 * the strip falls back to today's behaviour.
 */
class NineKeyContextRerankTest {

    private class FakeModel(
        private val ids: Map<String, Int>,
        private val bigrams: Map<Pair<Int, Int>, Float>,
        private val throwOnBigram: Boolean = false,
    ) : ContextScorer.LanguageModel {
        override fun id(word: String): Int = ids[word] ?: -1

        override fun unigram(id: Int): Float = 0f

        override fun normalizedBigram(previousId: Int, nextId: Int): Float {
            if (throwOnBigram) throw IllegalStateException("corrupt bigram table")
            return bigrams[previousId to nextId] ?: 0f
        }
    }

    /** 我 → 我们 is the acceptance pair from §18.2 二.1 (`wo` then `men`). */
    private fun pairModel(): FakeModel {
        val ids = mapOf("我" to 1, "你们" to 2, "我们" to 3, "请问" to 4)
        return FakeModel(ids, mapOf(1 to 3 to 2.3f))
    }

    @Test
    fun commonPairPromotesFollowingWord() {
        val scorer = ContextScorer(pairModel())
        val input = listOf("你们", "我们", "请问")

        val result = NineKeyRanking.rerankWordsWithContext(scorer, "我", input)

        assertEquals(listOf("我们", "你们", "请问"), result)
    }

    @Test
    fun blankPreviousTextKeepsOrderAndIdentity() {
        val scorer = ContextScorer(pairModel())
        val input = listOf("你们", "我们", "请问")

        for (previous in listOf(null, "", "   ")) {
            assertSame(input, NineKeyRanking.rerankWordsWithContext(scorer, previous, input))
        }
    }

    @Test
    fun nullScorerKeepsOrder() {
        val input = listOf("你们", "我们", "请问")

        assertSame(input, NineKeyRanking.rerankWordsWithContext(null, "我", input))
        // 单个候选/空列表连打分器都不用碰。
        val single = listOf("我们")
        assertSame(single, NineKeyRanking.rerankWordsWithContext(ContextScorer(pairModel()), "我", single))
        val empty = emptyList<String>()
        assertSame(empty, NineKeyRanking.rerankWordsWithContext(ContextScorer(pairModel()), "我", empty))
    }

    @Test
    fun disabledScorerKeepsOrder() {
        val input = listOf("你们", "我们", "请问")
        val disabled = ContextScorer(pairModel(), enabled = false)
        assertSame(input, NineKeyRanking.rerankWordsWithContext(disabled, "我", input))

        // 设置项把权重调到 0 等价于关闭。
        val weightless = ContextScorer(pairModel(), weight = 0.0)
        assertSame(input, NineKeyRanking.rerankWordsWithContext(weightless, "我", input))
    }

    @Test
    fun unknownContextKeepsOrder() {
        val input = listOf("你们", "我们", "请问")

        // 前文不在词表、候选不在词表：都拿不到概率，等价于无上下文。
        assertSame(
            input,
            NineKeyRanking.rerankWordsWithContext(ContextScorer(pairModel()), "张三", input),
        )
        val fruit = listOf("苹果", "香蕉")
        assertSame(fruit, NineKeyRanking.rerankWordsWithContext(ContextScorer(pairModel()), "我", fruit))
    }

    @Test
    fun brokenModelFallsBackToInputOrder() {
        val input = listOf("你们", "我们", "请问")
        val ids = mapOf("我" to 1, "我们" to 3, "你们" to 2, "请问" to 4)
        val throwing = ContextScorer(FakeModel(ids, emptyMap(), throwOnBigram = true))

        assertSame(input, NineKeyRanking.rerankWordsWithContext(throwing, "我", input))
    }

    @Test
    fun nanProbabilityFallsBackToInputOrder() {
        val ids = mapOf("我" to 1, "我们" to 3, "你们" to 2, "请问" to 4)
        val nanModel = FakeModel(ids, mapOf(1 to 2 to Float.NaN, 1 to 3 to Float.NaN))
        val input = listOf("你们", "我们", "请问")

        // NaN 不能进排序器（比较不可传递，顺序会随机抖动），必须原序返回。
        assertSame(
            input,
            NineKeyRanking.rerankWordsWithContext(ContextScorer(nanModel), "我", input),
        )
    }

    @Test
    fun candidateCountAndMembershipUnchanged() {
        val scorer = ContextScorer(pairModel())
        val input = listOf("你们", "我们", "请问")

        val result = NineKeyRanking.rerankWordsWithContext(scorer, "我", input)

        assertEquals(input.size, result.size)
        assertEquals(input.toSet(), result.toSet())
        assertEquals(input.sorted(), result.sorted())
    }

    @Test
    fun rerankIsFastEnough() {
        // 1000 候选 × 20 次：上下文重排在候选主路径的最后一步，必须留在毫秒级。
        val size = 1000
        val ids = HashMap<String, Int>(size + 1)
        ids["我"] = 0
        for (index in 0 until size) ids["词$index"] = index + 1
        val bigrams = HashMap<Pair<Int, Int>, Float>()
        for (index in 0 until 5) bigrams[0 to index + 1] = 2.0f
        val scorer = ContextScorer(FakeModel(ids, bigrams))
        val words = List(size) { "词$it" }

        // 预热：让 JIT 与排序器先跑起来，再测稳定态。
        repeat(2) { NineKeyRanking.rerankWordsWithContext(scorer, "我", words) }

        val start = System.nanoTime()
        repeat(20) { NineKeyRanking.rerankWordsWithContext(scorer, "我", words) }
        val elapsedMs = (System.nanoTime() - start) / 1_000_000.0

        assertTrue("20x1000 候选上下文重排耗时 ${elapsedMs}ms，超过 50ms 上限", elapsedMs < 50.0)
    }
}
