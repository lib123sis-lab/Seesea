// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import org.fcitx.fcitx5.android.input.handwriting.offline.HandwritingDecision
import org.fcitx.fcitx5.android.data.lm.BigramModel
import org.fcitx.fcitx5.android.data.lm.BigramScorer
import kotlin.math.ln

/** Candidate features exposed to the reranker; this keeps the scoring pure and JVM testable. */
internal data class HandwritingRerankItem(
    val text: String,
    val score: Double,
    val ctcProbability: Double?,
)

internal data class HandwritingRerankWeights(
    val w1: Double = 1.0,
    val w2: Double = 0.0,
    val w3: Double = 0.15,
)

/**
 * H2 rerank: `w1*logit_norm + w2*logP_bigram(prev, cur) + w3*boundedLog(freq)`.
 *
 * `logit_norm` is the candidate logit (CTC probability, or a logistic of a stroke SVM margin)
 * divided by [LOGIT_SCALE] so it stays roughly in -1..1. Bigram and frequency terms are
 * `ln(1 + value)` of the quantized model features. With no bigram model both model terms are zero,
 * so the CTC/margin order is preserved exactly. The bigram term is disabled for a single glyph
 * because there is no previous character to condition on.
 */
internal object HandwritingRerank {
    const val MAX_CANDIDATES = 10
    private const val LOGIT_SCALE = 6.0
    private const val EPSILON = 1e-4

    // Never start a load or wait for the mapping on the recognition thread.
    @JvmStatic
    fun readyLinePairs(context: android.content.Context): java.util.function.ToDoubleBiFunction<String, String>? {
        if (HandwritingBigram.scorer() == null) return null
        val score = pairSupport(HandwritingPreferences.rerankEnabled(context)) ?: return null
        return java.util.function.ToDoubleBiFunction { left, right -> score(left, right) }
    }

    // Used only with a ready, enabled pair scorer. The mapped vocabulary is already resident.
    @JvmStatic
    fun isLineWord(word: String): Boolean = (HandwritingBigram.scorer()?.id(word) ?: -1) >= 0

    fun pairSupport(enabled: Boolean): ((String, String) -> Double)? {
        if (!enabled) return null
        val scorer = HandwritingBigram.scorer()
        val pairs = HandwritingBigram.pairs()
        if (scorer == null && pairs == null) return null
        return { left, right ->
            val a = scorer?.id(left) ?: -1
            val b = scorer?.id(right) ?: -1
            val evidence = if (a < 0 || b < 0 || scorer == null) 0.0
                else ln(1.0 + scorer.normalizedBigram(a, b).toDouble().coerceAtLeast(0.0))
            if (evidence > 0.0 || pairs == null) evidence else pairs.support(left, right)
        }
    }

    fun score(
        item: HandwritingRerankItem,
        previous: String,
        scorer: BigramScorer?,
        weights: HandwritingRerankWeights,
    ): Double {
        val base = weights.w1 * logitNorm(item)
        if (scorer == null) return base
        val currentId = scorer.id(item.text)
        if (currentId < 0) return base
        // Frequency breaks close ties. A common glyph must not drown out clear ink
        // evidence merely because a rare character is absent from the language model.
        val prior = ln(1.0 + scorer.unigram(currentId).toDouble().coerceAtLeast(0.0))
        val frequency = weights.w3 * (prior / (1.0 + prior))
        val previousId = if (previous.isEmpty()) -1 else scorer.id(previous)
        val bigram = if (previousId < 0) 0.0 else weights.w2 * ln(1.0 + scorer.normalizedBigram(previousId, currentId).toDouble())
        return base + bigram + frequency
    }

    /**
     * @param enabled H2 switch; when false the caller's order (and length) is returned untouched.
     */
    fun rerank(
        items: List<HandwritingRerankItem>,
        previous: String,
        scorer: BigramScorer?,
        weights: HandwritingRerankWeights,
        enabled: Boolean = true,
    ): List<HandwritingRerankItem> {
        if (!enabled || items.size < 2) return items
        val scores = DoubleArray(items.size) { score(items[it], previous, scorer, weights) }
        return items.indices.sortedByDescending { scores[it] }
            .map { items[it] }
            .take(MAX_CANDIDATES)
    }

    /** Applies [rerank] to the immutable offline pipeline candidates while preserving identity. */
    fun rerankCandidates(
        candidates: List<HandwritingDecision.Candidate>,
        previous: String,
        scorer: BigramScorer?,
        weights: HandwritingRerankWeights,
    ): List<HandwritingDecision.Candidate> {
        if (candidates.size < 2) return candidates
        val items = candidates.map { HandwritingRerankItem(it.text, it.score, it.ctcProbability) }
        val order = rerank(items, previous, scorer, weights).map { it.text }
        val byText = candidates.associateBy { it.text }
        return order.mapNotNull { byText[it] }.take(MAX_CANDIDATES).ifEmpty { candidates }
    }

    private fun logitNorm(item: HandwritingRerankItem): Double {
        val probability = item.ctcProbability?.coerceIn(EPSILON, 1.0 - EPSILON)
            ?: (1.0 / (1.0 + kotlin.math.exp(-item.score))).coerceIn(EPSILON, 1.0 - EPSILON)
        return ln(probability / (1.0 - probability)) / LOGIT_SCALE
    }
}

/** Lazily maps the language model once; a failed load simply disables rerank. */
internal object HandwritingBigram {
    @Volatile private var scorer: BigramScorer? = null
    @Volatile private var frequent: InkPairs? = null
    @Volatile private var attempted = false

    fun pairs(): InkPairs? = frequent

    fun prepare(context: android.content.Context) {
        if (attempted) return
        synchronized(this) {
            if (attempted) return
            attempted = true
            Thread({
                frequent = runCatching {
                    InkPairs(context.applicationContext.assets.open("handwriting/ink-pairs.bin"))
                }.getOrNull()
                scorer = runCatching { BigramModel.open(context.applicationContext) }.getOrNull()
            }, "handwriting-bigram").apply { isDaemon = true }.start()
        }
    }

    fun scorer(): BigramScorer? = scorer
}
