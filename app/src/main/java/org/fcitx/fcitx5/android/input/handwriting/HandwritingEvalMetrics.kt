// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import org.fcitx.fcitx5.android.input.handwriting.offline.InkGeometry

internal data class HandwritingEvalMetrics(
    val count: Int,
    val top1: Double,
    val top5: Double,
    val meanRank: Double,
    val p50: Double,
    val p95: Double,
    /** Mean Levenshtein distance between the label and the first candidate (empty = missing). */
    val editDistance: Double = 0.0,
    /** Mean rank of successful hits (1..N); 0 when every sample missed. */
    val candidateRank: Double = 0.0,
)

/** Pure ranking entry point shared by the debug capture page and the JVM evaluation test. */
internal fun interface HandwritingStrokeClassifier {
    /** Returns candidate characters in descending score order. */
    fun classify(normalized: Array<Array<FloatArray>>, limit: Int): List<String>
}

internal object HandwritingEvalPipeline {
    /** Point sequence to normalized [-0.5, 0.5]-centred strokes; the only preprocessing step. */
    fun normalize(sample: HandwritingEvalSample): Array<Array<FloatArray>> =
        InkGeometry.normalize(sample.strokes.map { it.toTypedArray() })

    /** Point sequence to candidate characters. Bad ink yields an empty list, never an exception. */
    fun candidates(
        sample: HandwritingEvalSample,
        classifier: HandwritingStrokeClassifier,
        limit: Int = CANDIDATE_LIMIT,
    ): List<String> = runCatching {
        classifier.classify(normalize(sample), limit)
            .asSequence()
            .filter { it.codePointCount(0, it.length) == 1 }
            .distinct()
            .take(limit)
            .toList()
    }.getOrDefault(emptyList())

    const val CANDIDATE_LIMIT = 5
}

internal object HandwritingEvalMetricsCalculator {
    /** Rank used when the expected character is absent from the reported candidates. */
    const val MISSING_RANK = 21

    fun evaluate(labels: List<String>, candidates: List<List<String>>): HandwritingEvalMetrics {
        require(labels.isNotEmpty()) { "No evaluation samples" }
        require(labels.size == candidates.size) { "Label/candidate count mismatch" }
        val ranks = labels.indices.map { index ->
            val rank = candidates[index].indexOf(labels[index]) + 1
            if (rank > 0) rank else MISSING_RANK
        }
        val sorted = ranks.sorted()
        val hits = ranks.filter { it < MISSING_RANK }
        val distances = labels.indices.map { index ->
            levenshtein(labels[index], candidates[index].firstOrNull().orEmpty())
        }
        return HandwritingEvalMetrics(
            count = ranks.size,
            top1 = ranks.count { it <= 1 }.toDouble() / ranks.size,
            top5 = ranks.count { it <= 5 }.toDouble() / ranks.size,
            meanRank = ranks.average(),
            p50 = percentile(sorted, 50.0),
            p95 = percentile(sorted, 95.0),
            editDistance = distances.average(),
            candidateRank = if (hits.isEmpty()) 0.0 else hits.average(),
        )
    }

    fun empty(): HandwritingEvalMetrics = HandwritingEvalMetrics(0, 0.0, 0.0, 0.0, 0.0, 0.0)

    fun csvRow(name: String, metrics: HandwritingEvalMetrics): String =
        listOf(
            name,
            metrics.count,
            format(metrics.top1),
            format(metrics.top5),
            format(metrics.meanRank),
            format(metrics.p50),
            format(metrics.p95),
            format(metrics.editDistance),
            format(metrics.candidateRank),
        ).joinToString(",")

    fun csvHeader(): String = "set,count,top1,top5,mean_rank,p50,p95,editDistance,candidateRank"

    /** Levenshtein distance over code points; entries are single characters but this stays general. */
    fun levenshtein(a: String, b: String): Int {
        val left = a.codePoints().toArray()
        val right = b.codePoints().toArray()
        if (left.isEmpty()) return right.size
        if (right.isEmpty()) return left.size
        var previous = IntArray(right.size + 1) { it }
        var current = IntArray(right.size + 1)
        for (i in 1..left.size) {
            current[0] = i
            for (j in 1..right.size) {
                val cost = if (left[i - 1] == right[j - 1]) 0 else 1
                current[j] = minOf(current[j - 1] + 1, previous[j] + 1, previous[j - 1] + cost)
            }
            val swap = previous
            previous = current
            current = swap
        }
        return previous[right.size]
    }

    private fun percentile(sorted: List<Int>, percent: Double): Double {
        if (sorted.isEmpty()) return 0.0
        val rank = kotlin.math.ceil((percent / 100.0) * sorted.size).toInt()
            .coerceIn(1, sorted.size)
        return sorted[rank - 1].toDouble()
    }

    fun format(value: Double): String = "%.4f".format(java.util.Locale.US, value)
}
