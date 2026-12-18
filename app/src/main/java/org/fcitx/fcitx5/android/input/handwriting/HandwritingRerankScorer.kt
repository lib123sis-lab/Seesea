// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

/**
 * H2 rerank prototype. It is deliberately pure and UI-free: the offline engine supplies base
 * candidates, while [HandwritingRerankScorer] adds a bounded context/frequency bonus.
 *
 * Budget contract for the future UI integration: at most 24 candidates and no large models are
 * touched here, so a call stays well below 8 ms on the low-end devices targeted by this project.
 * The scorer never calls Android, the recognizer or the bigram model itself; callers pass cheap
 * lookup lambdas that already cache their data.
 */
internal data class ScoredCandidate(
    val text: String,
    val score: Double,
    /** Zero-based position supplied by the recognizer, retained for diagnostics. */
    val baseRank: Int,
)

internal object HandwritingRerankScorer {
    const val MAX_CANDIDATES = 24
    const val MAX_CONTEXT_CHARS = 4
    const val W_BASE = 1.0
    const val BASE_RANK_DECAY = 0.3
    const val W_PREDICT = 0.35
    const val W_FREQUENCY = 0.15
    const val BUDGET_MS = 8

    /**
     * Reranks [candidates] after [context].
     *
     * [predict] is a cheap context model: it receives a candidate character and returns a score in
     * roughly 0..1 (higher = more likely after the context). [frequency] returns a non-negative
     * occurrence count. Both default to neutral so existing recognition order is preserved.
     */
    fun score(
        candidates: List<String>,
        context: String,
        predict: (String) -> Double = { 0.0 },
        frequency: (String) -> Double = { 0.0 },
    ): List<ScoredCandidate> {
        if (candidates.isEmpty()) return emptyList()
        val tail = context.takeLast(MAX_CONTEXT_CHARS)
        val indexed = candidates
            .asSequence()
            .filter { it.isNotEmpty() }
            .distinct()
            .take(MAX_CANDIDATES)
            .mapIndexed { index, text ->
                // 基础分按名次缓慢衰减（0.3/名次），让上下文信号有机会把「易混字」
                // （未/末、己/已）从相邻名次提上来；1/(index+1) 衰减太快，W_PREDICT
                // 永远推不动第 2 名，实测就是 H2 白做。
                val base = W_BASE / (1.0 + BASE_RANK_DECAY * index)
                val contextual = if (tail.isEmpty()) 0.0 else W_PREDICT * predict(text).coerceIn(0.0, 1.0)
                val frequent = W_FREQUENCY * kotlin.math.ln(1.0 + frequency(text).coerceAtLeast(0.0))
                ScoredCandidate(text, base + contextual + frequent, index)
            }
            .toList()
        return indexed.sortedWith(compareByDescending<ScoredCandidate> { it.score }.thenBy { it.baseRank })
    }

    /** Convenience overload used by units that already have per-character context scores. */
    fun score(candidates: List<String>, context: String, scores: Map<String, Double>): List<ScoredCandidate> =
        score(candidates, context, predict = { scores[it] ?: 0.0 })

    /** Human-readable CSV row for the H2 design doc / future baseline report. */
    fun csvRow(context: String, scored: List<ScoredCandidate>): String =
        listOf(context, scored.joinToString("|") { "${it.text}:${"%.4f".format(java.util.Locale.US, it.score)}" })
            .joinToString(",")
}
