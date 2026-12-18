// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import org.fcitx.fcitx5.android.data.lm.BigramScorer
import org.junit.Assert.assertEquals
import org.junit.Test

class HandwritingRerankTest {
    @Test fun withoutAModelTheRecognitionOrderIsPreserved() {
        val items = listOf(item("未", 0.9), item("末", 0.4), item("木", 0.2))
        val reranked = HandwritingRerank.rerank(items, "天", null, HandwritingRerankWeights())
        assertEquals(listOf("未", "末", "木"), reranked.map { it.text })
    }

    @Test fun uncommonGlyphWithClearEvidenceSurvivesLargeFrequencyBias() {
        val scorer = FakeScorer(ids = mapOf("日" to 1), unigrams = mapOf(1 to 1000000f))
        for (rare in listOf("昱", "𠮷")) {
            val items = listOf(item(rare, 0.76), item("日", 0.24))
            assertEquals(rare, HandwritingRerank.rerank(items, "", scorer, HandwritingRerankWeights()).first().text)
        }
    }

    @Test fun frequencyPriorCanPromoteALowerProbabilityCandidate() {
        val items = listOf(item("甲", 0.5), item("乙", 0.5))
        val scorer = FakeScorer(
            ids = mapOf("甲" to 1, "乙" to 2),
            unigrams = mapOf(1 to 1f, 2 to 100f),
        )
        val reranked = HandwritingRerank.rerank(items, "", scorer, HandwritingRerankWeights(w1 = 0.0, w3 = 1.0))
        assertEquals(listOf("乙", "甲"), reranked.map { it.text })
    }

    @Test fun previousCharacterBigramBreaksATieWhenEnabled() {
        val items = listOf(item("器", 0.5), item("气", 0.5))
        val scorer = FakeScorer(
            ids = mapOf("天" to 9, "器" to 2, "气" to 1),
            bigrams = mapOf((9 to 1) to 4f, (9 to 2) to 0.5f),
        )
        val reranked = HandwritingRerank.rerank(items, "天", scorer, HandwritingRerankWeights(w1 = 0.0, w2 = 1.0, w3 = 0.0))
        assertEquals(listOf("气", "器"), reranked.map { it.text })
    }

    @Test fun singleGlyphWithoutContextIgnoresTheBigramWeight() {
        val items = listOf(item("器", 0.5), item("气", 0.5))
        val scorer = FakeScorer(
            ids = mapOf("天" to 9, "器" to 2, "气" to 1),
            bigrams = mapOf((9 to 1) to 4f),
        )
        val reranked = HandwritingRerank.rerank(items, "", scorer, HandwritingRerankWeights(w1 = 0.0, w2 = 1.0, w3 = 0.0))
        assertEquals(listOf("器", "气"), reranked.map { it.text })
    }

    @Test fun outputIsCappedAtTenCandidates() {
        val items = (1..12).map { item("字$it", 1.0 - it * 0.01) }
        val reranked = HandwritingRerank.rerank(items, "", null, HandwritingRerankWeights())
        assertEquals(HandwritingRerank.MAX_CANDIDATES, reranked.size)
        assertEquals("字1", reranked.first().text)
    }

    @Test fun ctcProbabilityAndStrokeMarginAreComparable() {
        val ctc = HandwritingRerankItem("未", 0.9, 0.9)
        val stroke = HandwritingRerankItem("末", 1.25, null)
        val weights = HandwritingRerankWeights()
        val ctcScore = HandwritingRerank.score(ctc, "", null, weights)
        val strokeScore = HandwritingRerank.score(stroke, "", null, weights)
        assertEquals(true, ctcScore > strokeScore)
    }

    @Test fun disablingRerankKeepsTheFusedOrderAndDoesNotTruncate() {
        val items = (1..12).map { item("字$it", 1.0 - it * 0.01) }
        val scorer = FakeScorer(
            ids = mapOf("字12" to 12, "字1" to 1),
            unigrams = mapOf(12 to 100f, 1 to 1f),
        )
        val reranked = HandwritingRerank.rerank(
            items, "", scorer, HandwritingRerankWeights(w1 = 0.0, w3 = 1.0), enabled = false,
        )
        assertEquals(items, reranked)
    }

    private fun item(text: String, score: Double) = HandwritingRerankItem(text, score, score)

    private class FakeScorer(
        private val ids: Map<String, Int> = emptyMap(),
        private val unigrams: Map<Int, Float> = emptyMap(),
        private val bigrams: Map<Pair<Int, Int>, Float> = emptyMap(),
    ) : BigramScorer {
        override fun id(word: String): Int = ids[word] ?: -1
        override fun unigram(id: Int): Float = unigrams[id] ?: 0f
        override fun normalizedBigram(prev: Int, next: Int): Float = bigrams[prev to next] ?: 0f
    }
}
