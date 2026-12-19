// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Filesystem layout for debug evaluation samples.
 *
 * Individual files keep the historical `filesDir/handwriting-eval/<codePoint>-<n>.json` layout.
 * A capture session additionally writes `samples-<yyyyMMdd>.json` so a whole 200-character run can
 * be pulled as one file; [HandwritingEvalRunner.loadSamples] merges both forms by (char, attempt).
 */
internal object HandwritingEvalStore {
    fun directory(context: Context): File = File(context.filesDir, "handwriting-eval")

    fun file(context: Context, codePoint: Int, attempt: Int): File =
        File(directory(context), "$codePoint-$attempt.json")

    fun save(context: Context, sample: HandwritingEvalSample): File? {
        return runCatching {
            val dir = directory(context)
            if (!dir.isDirectory && !dir.mkdirs()) return null
            file(context, sample.codePoint, sample.attempt).also { it.writeText(sample.toJson()) }
        }.getOrNull()
    }

    /** Appends or replaces one attempt in today's session file. */
    fun saveBatch(context: Context, sample: HandwritingEvalSample, now: Long = System.currentTimeMillis()): File? {
        return runCatching {
            val dir = directory(context)
            if (!dir.isDirectory && !dir.mkdirs()) return null
            val target = batchFile(context, now)
            val existing = if (target.isFile) HandwritingEvalSample.listFromJson(target.readText()) else emptyList()
            val merged = (existing.filterNot {
                it.codePoint == sample.codePoint && it.attempt == sample.attempt
            } + sample).sortedWith(compareBy({ it.codePoint }, { it.attempt }))
            target.writeText(HandwritingEvalSample.batchToJson(merged))
            target
        }.getOrNull()
    }

    fun batchFile(context: Context, now: Long = System.currentTimeMillis()): File {
        val stamp = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(now))
        return File(directory(context), "samples-$stamp.json")
    }

    /** All attempts for one character, including those only present in a session batch. */
    fun attempts(context: Context, codePoint: Int): List<Int> =
        attemptsIndex(context)[codePoint].orEmpty().sorted()

    /** One pass over all files; the capture dialog uses this instead of scanning 200 times. */
    fun attemptsIndex(context: Context): Map<Int, Set<Int>> =
        allSamples(context).groupBy({ it.codePoint }, { it.attempt }).mapValues { it.value.toSet() }

    /** Historical per-attempt files, excluding session batches. */
    fun samples(context: Context): List<File> = directory(context)
        .listFiles { file -> file.isFile && file.name.endsWith(".json") && !file.name.startsWith(BATCH_PREFIX) }
        ?.sortedBy { it.name }
        ?: emptyList()

    /** Session batches in pull order. */
    fun batches(context: Context): List<File> = directory(context)
        .listFiles { file -> file.isFile && file.name.startsWith(BATCH_PREFIX) && file.name.endsWith(".json") }
        ?.sortedBy { it.name }
        ?: emptyList()

    fun allSamples(context: Context): List<HandwritingEvalSample> {
        val singles = samples(context).mapNotNull { file ->
            runCatching { HandwritingEvalSample.fromJson(file.readText()) }.getOrNull()
        }
        val batched = batches(context).flatMap { file ->
            runCatching { HandwritingEvalSample.listFromJson(file.readText()) }.getOrDefault(emptyList())
        }
        return (singles + batched)
            .distinctBy { it.codePoint to it.attempt }
            .sortedWith(compareBy({ it.codePoint }, { it.attempt }))
    }

    private const val BATCH_PREFIX = "samples-"
}
