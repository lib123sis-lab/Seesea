package org.fcitx.fcitx5.android.data.ranking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ln

/**
 * 二.1 上下文打分器的单测：全部使用假模型，不加载 5.6MB 的 `zh-bigram.bin`。
 */
class ContextScorerTest {

    /** 只认识 [words] 里的词、[bigrams] 里给出的搭配。 */
    private class FakeModel(
        private val words: Map<String, Int>,
        private val bigrams: Map<Pair<Int, Int>, Float> = emptyMap(),
    ) : ContextScorer.LanguageModel {
        override fun id(word: String): Int = words[word] ?: -1

        override fun unigram(id: Int): Float = 0f

        override fun normalizedBigram(previousId: Int, nextId: Int): Float =
            bigrams[previousId to nextId] ?: 0f
    }

    private fun model(): FakeModel = FakeModel(
        words = mapOf("我们" to 1, "你" to 2, "今天" to 3, "好" to 4),
        bigrams = mapOf(
            (1 to 2) to 2.3025851f, // ln(10)：一个很强的常见搭配
            (3 to 4) to 0.6931472f, // ln(2)
        ),
    )

    @Test
    fun matchingContextAddsBonus() {
        val scorer = ContextScorer(model())
        // bonus = 0.15 * ln(1 + ln(10)) ≈ 0.15 * ln(3.3026)
        val expected = 0.15 * ln(1.0 + 2.3025851)
        assertEquals(expected, scorer.score("我们", "你"), 1e-6)
        assertTrue(scorer.score("我们", "你") > 0.0)
        assertEquals(1.0 + expected, scorer.factor("我们", "你"), 1e-6)
    }

    @Test
    fun noContextScoresZero() {
        val scorer = ContextScorer(model())
        assertEquals(0.0, scorer.score(null, "你"), 0.0)
        assertEquals(0.0, scorer.score("", "你"), 0.0)
        assertEquals(0.0, scorer.score("   ", "你"), 0.0)
        assertEquals(1.0, scorer.factor(null, "你"), 0.0)
    }

    @Test
    fun disabledScorerScoresZero() {
        val scorer = ContextScorer(model(), enabled = false)
        assertEquals(0.0, scorer.score("我们", "你"), 0.0)
        assertEquals(1.0, scorer.factor("我们", "你"), 0.0)

        // 打开设置项后立刻恢复。
        scorer.enabled = true
        assertTrue(scorer.score("我们", "你") > 0.0)
    }

    @Test
    fun scorerWithoutModelScoresZero() {
        val scorer = ContextScorer(null)
        assertEquals(0.0, scorer.score("我们", "你"), 0.0)
        assertTrue(!scorer.hasModel)
        assertEquals(0.0, ContextScorer.disabled().score("我们", "你"), 0.0)
    }

    @Test
    fun unknownWordOrUnseenPairScoresZero() {
        val scorer = ContextScorer(model())
        assertEquals(0.0, scorer.score("我们", "外星词"), 0.0)
        assertEquals(0.0, scorer.score("外星词", "你"), 0.0)
        // 两个词都在词表里，但这个搭配没见过。
        assertEquals(0.0, scorer.score("今天", "你"), 0.0)
    }

    @Test
    fun fallsBackToLastWordOfACommittedSentence() {
        val scorer = ContextScorer(model())
        // "我" 不在词表里，"今天" 在；从尾部回退应该找到 "今天"。
        assertTrue(scorer.score("我今天", "好") > 0.0)
        // 末尾标点先去掉，否则 "我们。" 永远配不上。
        assertTrue(scorer.score("我们。", "你") > 0.0)
    }

    @Test
    fun bonusIsCappedAndWeightIsClamped() {
        val strong = FakeModel(mapOf("a" to 1, "b" to 2), mapOf((1 to 2) to 100f))
        val scorer = ContextScorer(strong, weight = 99.0)
        assertEquals(ContextScorer.MAX_WEIGHT, scorer.weight, 0.0)
        assertEquals(ContextScorer.MAX_BONUS, scorer.score("a", "b"), 1e-9)
        assertEquals(ContextScorer.MAX_FACTOR, scorer.factor("a", "b"), 1e-9)
    }

    @Test
    fun zeroWeightBehavesLikeDisabled() {
        val scorer = ContextScorer(model(), weight = 0.0)
        assertEquals(0.0, scorer.score("我们", "你"), 0.0)
    }

    @Test
    fun scoreAllKeepsCandidateOrder() {
        val scorer = ContextScorer(model())
        val scores = scorer.scoreAll("我们", listOf("你", "好", "外星词"))
        assertEquals(3, scores.size)
        assertTrue(scores[0] > 0.0)
        assertEquals(0.0, scores[1], 0.0)
        assertEquals(0.0, scores[2], 0.0)
    }

    // ---- 稳定重排 API（rerank / rerankWords）的三条契约 ----

    @Test
    fun rerankPromotesContextMatchAndKeepsLength() {
        val scorer = ContextScorer(model())
        val candidates = listOf(
            ContextScorer.Scored("好", 1.0),
            ContextScorer.Scored("你", 1.0),
        )
        val reranked = scorer.rerank("我们", candidates)
        assertEquals(2, reranked.size)
        // "你" 命中我们→你，乘上 factor(我们,你) > 1，越过并列的 "好"。
        assertEquals("你", reranked[0].word)
        assertEquals(scorer.factor("我们", "你"), reranked[0].score, 1e-9)
        assertTrue(reranked[0].score > 1.0)
        assertEquals(1.0, reranked[1].score, 1e-9)
    }

    @Test
    fun rerankKeepsRelativeOrderOfEqualScores() {
        val scorer = ContextScorer(model())
        // 两个都没吃到加成、分数并列：必须保持传入顺序（同分保序）。
        val candidates = listOf(
            ContextScorer.Scored("好", 2.0),
            ContextScorer.Scored("外星词", 2.0),
            ContextScorer.Scored("今天", 2.0),
        )
        val reranked = scorer.rerank("我们", candidates)
        assertEquals(listOf("好", "外星词", "今天"), reranked.map { it.word })
    }

    @Test
    fun rerankReturnsInputUnchangedWhenNothingMatches() {
        val scorer = ContextScorer(model())
        val candidates = listOf(ContextScorer.Scored("外星词", 3.0), ContextScorer.Scored("好", 1.0))
        // 没有任何候选命中搭配：恒等返回同一个对象，调用方可据此跳过重绘。
        assertTrue(scorer.rerank("我们", candidates) === candidates)
    }

    @Test
    fun rerankIsIdentityWhenDisabledOrWeightless() {
        val disabled = ContextScorer(model(), enabled = false)
        val candidates = listOf(ContextScorer.Scored("好", 1.0), ContextScorer.Scored("你", 1.0))
        assertTrue(disabled.rerank("我们", candidates) === candidates)

        val weightless = ContextScorer(model(), weight = 0.0)
        assertTrue(weightless.rerank("我们", candidates) === candidates)

        val noModel = ContextScorer(null)
        assertTrue(noModel.rerank("我们", candidates) === candidates)
    }

    @Test
    fun rerankFallsBackToInputWhenModelThrows() {
        val throwing = object : ContextScorer.LanguageModel {
            override fun id(word: String): Int = 1
            override fun unigram(id: Int): Float = 0f
            override fun normalizedBigram(previousId: Int, nextId: Int): Float =
                throw IllegalStateException("corrupt model")
        }
        val scorer = ContextScorer(throwing)
        val candidates = listOf(ContextScorer.Scored("好", 1.0), ContextScorer.Scored("你", 2.0))
        assertTrue(scorer.rerank("我们", candidates) === candidates)
    }

    @Test
    fun rerankDoesNotMultiplyNonPositiveScores() {
        val scorer = ContextScorer(model())
        val candidates = listOf(
            ContextScorer.Scored("你", 0.0),
            ContextScorer.Scored("好", 5.0),
        )
        val reranked = scorer.rerank("我们", candidates)
        // 0 分候选不乘系数，仍为 0；有正分的候选照常放大。
        assertEquals(0.0, reranked.first { it.word == "你" }.score, 0.0)
        assertEquals(5.0, reranked.first { it.word == "好" }.score, 1e-9)
    }

    @Test
    fun rerankWordsUsesDeclaredOrderAsBaseline() {
        val scorer = ContextScorer(model())
        // 没有基数分时所有候选同为 1.0；命中搭配的 "你" 上浮，同分靠稳定排序保序。
        val reranked = scorer.rerankWords("我们", listOf("好", "你"))
        assertEquals(listOf("你", "好"), reranked)

        // 关闭后原样返回。
        val disabled = ContextScorer(model(), enabled = false)
        assertEquals(listOf("好", "你"), disabled.rerankWords("我们", listOf("好", "你")))
    }
}
