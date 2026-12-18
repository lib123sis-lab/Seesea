// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import org.fcitx.fcitx5.android.input.handwriting.offline.HandwritingFusion
import org.fcitx.fcitx5.android.input.handwriting.offline.NeuralModel
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * H1 baseline runner: replays the captured [HandwritingEvalSample]s through the *current* engine
 * and reports top-1/top-5 per subset (common / similar / complex / all).
 *
 * The recognition call is injected so the runner stays testable without Android: production
 * passes [offlineClassifier], tests pass a fake. Samples without a successful recognition are
 * counted as [HandwritingEvalMetricsCalculator.MISSING_RANK], never dropped, so a broken engine
 * cannot inflate the score by shrinking the denominator.
 */
internal object HandwritingEvalRunner {

    const val SUBSET_ALL = "all"
    const val SUBSET_COMMON = "common"
    const val SUBSET_SIMILAR = "similar"
    const val SUBSET_COMPLEX = "complex"

    data class Failure(val label: String, val candidates: List<String>, val rank: Int)

    data class Report(
        val rows: List<Pair<String, HandwritingEvalMetrics>>,
        val failures: Int,
        val csv: String,
        val startedAt: Long,
        val failureSamples: List<Failure> = emptyList(),
    ) {
        fun line(name: String): HandwritingEvalMetrics? = rows.firstOrNull { it.first == name }?.second
    }

    /** Which eval subset a character belongs to; unknown characters fall into [SUBSET_COMPLEX]. */
    fun subsetOf(char: String): String = when (char) {
        in HandwritingEvalSet.common -> SUBSET_COMMON
        in HandwritingEvalSet.similar -> SUBSET_SIMILAR
        else -> SUBSET_COMPLEX
    }

    /**
     * Evaluate [samples] sequentially. [recognize] must invoke `onCandidates` exactly once for each
     * sample (with an empty list when recognition failed) before calling `onFinished`, so the
     * runner can keep the denominator stable.
     */
    fun evaluate(
        samples: List<HandwritingEvalSample>,
        recognize: (HandwritingEvalSample, (List<String>) -> Unit, (Throwable) -> Unit) -> Unit,
        onFinished: (Report) -> Unit,
    ) {
        if (samples.isEmpty()) {
            onFinished(report(emptyList(), emptyList(), 0, System.currentTimeMillis()))
            return
        }
        val startedAt = System.currentTimeMillis()
        val labels = ArrayList<String>(samples.size)
        val candidates = ArrayList<List<String>>(samples.size)
        var failures = 0
        var index = 0

        fun step() {
            if (index >= samples.size) {
                onFinished(report(samples, candidates, failures, startedAt))
                return
            }
            val sample = samples[index]
            recognize(sample, { found ->
                labels += sample.char
                if (found.isEmpty()) failures++
                candidates += found
                index++
                step()
            }, {
                labels += sample.char
                candidates += emptyList<String>()
                failures++
                index++
                step()
            })
        }
        step()
    }

    internal fun report(
        samples: List<HandwritingEvalSample>,
        candidates: List<List<String>>,
        failures: Int,
        startedAt: Long,
    ): Report {
        val rows = ArrayList<Pair<String, HandwritingEvalMetrics>>(4)
        val labels = samples.map { it.char }
        if (samples.isNotEmpty() && samples.size == candidates.size) {
            val subsets = linkedMapOf(
                SUBSET_ALL to samples.indices.toList(),
                SUBSET_COMMON to samples.indices.filter { subsetOf(labels[it]) == SUBSET_COMMON },
                SUBSET_SIMILAR to samples.indices.filter { subsetOf(labels[it]) == SUBSET_SIMILAR },
                SUBSET_COMPLEX to samples.indices.filter { subsetOf(labels[it]) == SUBSET_COMPLEX },
            )
            subsets.forEach { (name, indexes) ->
                rows += name to if (indexes.isEmpty()) {
                    HandwritingEvalMetricsCalculator.empty()
                } else {
                    HandwritingEvalMetricsCalculator.evaluate(
                        indexes.map { labels[it] },
                        indexes.map { candidates[it] },
                    )
                }
            }
        }
        val failureSamples = samples.indices.mapNotNull { i ->
            val candidatesForSample = candidates.getOrNull(i).orEmpty()
            val rank = candidatesForSample.indexOf(labels.getOrNull(i).orEmpty()) + 1
            if (rank in 1..5) null
            else Failure(
                label = labels.getOrNull(i).orEmpty(),
                candidates = candidatesForSample.take(5),
                rank = if (rank > 0) rank else HandwritingEvalMetricsCalculator.MISSING_RANK,
            )
        }.take(10)
        return Report(rows, failures, csv(rows, failures), startedAt, failureSamples)
    }

    internal fun csv(rows: List<Pair<String, HandwritingEvalMetrics>>, failures: Int): String =
        buildString {
            append(HandwritingEvalMetricsCalculator.csvHeader())
            append(",failures")
            append('\n')
            rows.forEach { (name, metrics) ->
                append(HandwritingEvalMetricsCalculator.csvRow(name, metrics))
                append(',').append(failures)
                append('\n')
            }
        }

    /** Human-readable summary for the debug dialog: four baseline rows plus the first ten misses. */
    fun summary(report: Report): String = buildString {
        report.rows.forEach { (name, m) ->
            append(name)
            append(": n=").append(m.count)
            append(" top1=").append(HandwritingEvalMetricsCalculator.format(m.top1))
            append(" top5=").append(HandwritingEvalMetricsCalculator.format(m.top5))
            append(" p95=").append(HandwritingEvalMetricsCalculator.format(m.p95))
            append(" edit=").append(HandwritingEvalMetricsCalculator.format(m.editDistance))
            append(" rank=").append(HandwritingEvalMetricsCalculator.format(m.candidateRank))
            append('\n')
        }
        append("failed=").append(report.failures)
        if (report.failureSamples.isNotEmpty()) {
            append('\n')
            append("失败样例:")
            report.failureSamples.take(10).forEach { failure ->
                append('\n').append(failure.label).append(" → ")
                append(failure.candidates.joinToString("|").ifEmpty { "∅" })
                append(" @").append(failure.rank)
            }
        }
    }

    /** Persist the CSV and return the file, so a pulled report can be attached to the baseline doc. */
    fun writeReport(context: android.content.Context, report: Report): File? = runCatching {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(report.startedAt))
        val dir = HandwritingEvalStore.directory(context)
        dir.mkdirs()
        File(dir, "report-$stamp.csv").apply { writeText(report.csv) }
    }.getOrNull()

    fun loadSamples(context: android.content.Context): List<HandwritingEvalSample> =
        HandwritingEvalStore.allSamples(context)
            .sortedWith(compareBy({ HandwritingEvalSet.all.indexOf(it.char) }, { it.attempt }))

    /** Compare both decoders on exactly the same strokes, before contextual reranking. */
    fun withModelScores(
        report: Report, labels: List<String>, tracks: List<List<String>>, images: List<List<String>>,
    ): Report {
        if (labels.isEmpty()) return report
        require(labels.size == tracks.size && labels.size == images.size)
        val rows = report.rows + listOf(
            "track" to HandwritingEvalMetricsCalculator.evaluate(labels, tracks),
            "image" to HandwritingEvalMetricsCalculator.evaluate(labels, images),
        )
        return report.copy(rows = rows, csv = csv(rows, report.failures))
    }

    fun candidateTexts(fused: NeuralModel.Fused): List<String> = HandwritingFusion.fuse(
        HandwritingFusion.track(fused.track),
        HandwritingFusion.image(fused.image?.candidates.orEmpty()),
    ).map { it.text }
}
