// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.ranking

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.utils.appContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * G2/G1: portable learning-record helpers.
 *
 * The live table stays `files/user-ranking/usage.tsv`; this object only classifies,
 * merges and renders it. Codes are classified by shape, not by whose keyboard wrote
 * them: all-digit codes belong to the nine-key pool, all-letter codes to the
 * twenty-six-key pool. A word seen in both pools becomes a shared alias so a later
 * B3 integration can make `xs` and `97` reach the same entry.
 */
object LearningRecords {

    const val SCHEMA_VERSION = 2
    const val MAX_COUNT = 1_000.0
    const val CALIBRATION_MIN = 0.8
    const val CALIBRATION_MAX = 1.25

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Serializable
    enum class Layout {
        @SerialName("alphabet") ALPHABET,
        @SerialName("nine-key") NINE_KEY,
        @SerialName("other") OTHER
    }

    @Serializable
    data class Meta(
        val schemaVersion: Int = SCHEMA_VERSION,
        val exportedAt: Long,
        val rows: Int,
        val alphabetRows: Int,
        val nineKeyRows: Int,
        val sharedWords: Int,
        val calibrationFactor: Double,
        val layouts: List<Layout> = listOf(Layout.ALPHABET, Layout.NINE_KEY)
    )

    @Serializable
    data class Alias(
        val word: String,
        val alphabetCodes: List<String>,
        val nineKeyCodes: List<String>,
        val count: Double
    )

    data class Stats(
        val alphabetRows: Int,
        val nineKeyRows: Int,
        val sharedWords: Int,
        val totalRows: Int
    )

    fun layoutOf(code: String): Layout {
        if (code.isEmpty()) return Layout.OTHER
        if (code.all { it in '2'..'9' }) return Layout.NINE_KEY
        if (code.all { it in 'a'..'z' }) return Layout.ALPHABET
        return Layout.OTHER
    }

    private const val T9_DIGITS = "22233344455566677778889999"

    /** B3: `xs` → `97`; null when [letters] is not a pure ASCII letter code. */
    fun nineKeyAlias(letters: String): String? {
        if (letters.isEmpty() || letters.any { it !in 'a'..'z' }) return null
        return buildString(letters.length) {
            letters.forEach { append(T9_DIGITS[it - 'a']) }
        }
    }

    fun stats(entries: List<UserCandidateRanker.Entry>): Stats {
        val alphabet = entries.count { layoutOf(it.code) == Layout.ALPHABET }
        val nineKey = entries.count { layoutOf(it.code) == Layout.NINE_KEY }
        return Stats(
            alphabetRows = alphabet,
            nineKeyRows = nineKey,
            sharedWords = aliases(entries).size,
            totalRows = entries.size
        )
    }

    /** One alias per word whose code appears in both pools; codes are deduplicated and sorted. */
    fun aliases(entries: List<UserCandidateRanker.Entry>): List<Alias> =
        buildList { forEachAlias(entries, ::add) }

    /** Sort references once. No per-word buckets for the many words without a second layout. */
    private fun forEachAlias(entries: List<UserCandidateRanker.Entry>, emit: (Alias) -> Unit) {
        val ordered = entries.sortedBy { it.word }
        var start = 0
        while (start < ordered.size) {
            val word = ordered[start].word
            var end = start + 1
            while (end < ordered.size && ordered[end].word == word) end++
            if (end > start + 1) {
                val rows = ordered.subList(start, end).filter { it.count > 0 && it.count.isFinite() }
                val alphabet = rows.filter { layoutOf(it.code) == Layout.ALPHABET }.map { it.code }.distinct().sorted()
                val nineKey = rows.filter { layoutOf(it.code) == Layout.NINE_KEY }.map { it.code }.distinct().sorted()
                if (alphabet.isNotEmpty() && nineKey.isNotEmpty()) {
                    emit(Alias(word, alphabet, nineKey, rows.sumOf { it.count }))
                }
            }
            start = end
        }
    }

    /**
     * G1 merge: the same (code, word) sums counts, capped at [MAX_COUNT]; the newer
     * timestamp wins. Rows are never dropped for being older. The result is sorted by
     * recency then code/word so the TSV stays stable across retries.
     */
    fun mergeSummed(
        local: List<UserCandidateRanker.Entry>,
        incoming: List<UserCandidateRanker.Entry>,
        maxCount: Double = MAX_COUNT
    ): List<UserCandidateRanker.Entry> {
        val merged = LinkedHashMap<Pair<String, String>, UserCandidateRanker.Entry>()
        fun put(entry: UserCandidateRanker.Entry) {
            if (entry.code.isEmpty() || entry.word.isEmpty()) return
            if (!entry.count.isFinite() || entry.count <= 0.0 || entry.lastUsedMs < 0L) return
            val key = entry.code to entry.word
            val previous = merged[key]
            merged[key] = if (previous == null) entry else entry.copy(
                count = (previous.count + entry.count).coerceAtMost(maxCount),
                lastUsedMs = maxOf(previous.lastUsedMs, entry.lastUsedMs)
            )
        }
        local.forEach(::put)
        incoming.forEach(::put)
        return merged.values.sortedWith(
            compareByDescending<UserCandidateRanker.Entry> { it.lastUsedMs }
                .thenBy { it.code }
                .thenBy { it.word }
        )
    }

    /** Human-readable CSV included in every new export: code,word,count,lastUsed. */
    fun summaryCsv(entries: List<UserCandidateRanker.Entry>): ByteArray =
        buildString { writeSummary(mergeSummed(emptyList(), entries), this) }.toByteArray(Charsets.UTF_8)

    internal fun writeSummary(ordered: List<UserCandidateRanker.Entry>, output: Appendable) = with(output) {
        appendLine("code,word,count,lastUsedMs")
        for (entry in ordered) {
            append(csvCell(entry.code)).append(',')
            append(csvCell(entry.word)).append(',')
            append(entry.count.toString()).append(',')
            append(entry.lastUsedMs.toString()).append('\n')
        }
    }

    fun metaJson(entries: List<UserCandidateRanker.Entry>, now: Long, factor: Double): ByteArray =
        metaJson(stats(entries), now, factor)

    internal fun metaJson(stats: Stats, now: Long, factor: Double): ByteArray {
        return json.encodeToString(
            Meta.serializer(),
            Meta(
                exportedAt = now,
                rows = stats.totalRows,
                alphabetRows = stats.alphabetRows,
                nineKeyRows = stats.nineKeyRows,
                sharedWords = stats.sharedWords,
                calibrationFactor = factor.coerceIn(CALIBRATION_MIN, CALIBRATION_MAX)
            )
        ).toByteArray(Charsets.UTF_8)
    }

    fun parseMeta(text: String): Meta? = runCatching { json.decodeFromString(Meta.serializer(), text) }.getOrNull()

    /** Alias TSV is an import artifact, not part of the live `usage.tsv` schema. */
    fun aliasTsv(entries: List<UserCandidateRanker.Entry>): ByteArray =
        buildString { writeAliases(entries, this) }.toByteArray(Charsets.UTF_8)

    internal fun writeAliases(entries: List<UserCandidateRanker.Entry>, output: Appendable): Int = with(output) {
        var shared = 0
        appendLine("word\talphabetCodes\tnineKeyCodes\tcount")
        forEachAlias(entries) { alias ->
            append(tsvCell(alias.word)).append('\t')
            append(alias.alphabetCodes.joinToString(",")).append('\t')
            append(alias.nineKeyCodes.joinToString(",")).append('\t')
            append(alias.count.toString()).append('\n')
            shared++
        }
        shared
    }

    fun parseAliases(text: String): List<Alias> {
        val result = ArrayList<Alias>()
        for (line in text.lineSequence()) {
            if (line.isBlank() || line.startsWith("word\t")) continue
            val parts = line.trimEnd('\r').split('\t')
            if (parts.size != 4) continue
            val word = parts[0].trim()
            val alphabet = parts[1].split(',').map { it.trim() }.filter { it.isNotEmpty() }
            val nineKey = parts[2].split(',').map { it.trim() }.filter { it.isNotEmpty() }
            val count = parts[3].toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: continue
            if (word.isEmpty() || alphabet.isEmpty() || nineKey.isEmpty()) continue
            result += Alias(word, alphabet, nineKey, count)
        }
        return result
    }

    /**
     * C7: bounded calibration from local selection/skip counters. The factor is neutral at
     * 1.0, never below [CALIBRATION_MIN] or above [CALIBRATION_MAX], so a noisy log cannot
     * cause monotonic score explosion. It is applied to display/export scores, not written
     * back into a different count scale.
     */
    fun calibrationFactor(selected: Long, skipped: Long): Double {
        val s = selected.coerceAtLeast(0L)
        val k = skipped.coerceAtLeast(0L)
        if (s + k == 0L) return 1.0
        val raw = (s + 1.0) / (s + k + 1.0)
        // Neutral 0.5 maps to 1.0; observed acceptance shifts within the bounded range.
        val factor = 1.0 + (raw - 0.5) * 0.5
        return factor.coerceIn(CALIBRATION_MIN, CALIBRATION_MAX)
    }

    data class EventCounts(val selected: Long = 0L, val skipped: Long = 0L)

    /**
     * Reads the optional local event log (`files/user-ranking/selection.log`, one
     * `select<TAB>word` or `skip<TAB>word` per line). The file is local-only and is never
     * exported. Missing or malformed logs collapse to zero events, i.e. a neutral factor.
     */
    fun eventCounts(log: java.io.File?): EventCounts {
        if (log == null || !log.isFile || log.length() > 2L * 1024 * 1024) return EventCounts()
        return runCatching {
            var selected = 0L
            var skipped = 0L
            for (line in log.readLines(Charsets.UTF_8)) {
                val kind = line.substringBefore('\t')
                val word = line.substringAfter('\t', "")
                if (word.isBlank()) continue
                when (kind) {
                    "select" -> selected++
                    "skip" -> skipped++
                }
            }
            EventCounts(selected, skipped)
        }.getOrDefault(EventCounts())
    }

    fun calibrationFactorFor(log: java.io.File?): Double {
        val counts = eventCounts(log)
        return calibrationFactor(counts.selected, counts.skipped)
    }

    private fun csvCell(value: String): String =
        if (value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + value.replace("\"", "\"\"") + "\"" else value

    private fun tsvCell(value: String): String = value.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')

    /**
     * UI bridge: writes a portable ZIP snapshot of the live learning records.
     *
     * Entry layout: `meta.json` ([Meta]), `usage.tsv` (the live `files/user-ranking/usage.tsv`)
     * and `aliases.tsv` when the alias store exists. The implementation is intentionally small
     * so the ranking core can replace it without changing callers; returns the number of rows
     * written and never throws.
     */
    suspend fun backupTo(uri: Uri): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val context = appContext
            val ranker = UserCandidateRanker.get(context)
            val snapshot = ranker.backupSnapshot()
            val rows = snapshot.entries
            require(rows.size <= UserCandidateRanker.MAX_IMPORT_ROWS)
            val stats = stats(rows)
            val meta = Meta(
                exportedAt = System.currentTimeMillis(),
                rows = stats.totalRows,
                alphabetRows = stats.alphabetRows,
                nineKeyRows = stats.nineKeyRows,
                sharedWords = stats.sharedWords,
                calibrationFactor = 1.0
            )
            val metaText = json.encodeToString(meta)
            context.contentResolver.openOutputStream(uri)?.use { stream ->
                ZipOutputStream(BufferedOutputStream(stream)).use { zip ->
                    zip.putNextEntry(ZipEntry("meta.json"))
                    zip.write(metaText.toByteArray(StandardCharsets.UTF_8))
                    zip.closeEntry()
                    zip.putNextEntry(ZipEntry("usage.tsv"))
                    RankingBackupIO.write(zip, UserCandidateRanker.MAX_IMPORT_BYTES) { writer ->
                        snapshot.choices.forEach { RankingBackupIO.validate(it); it.usage(writer) }
                    }
                    zip.closeEntry()
                    val aliases = LearningAliasStore.file(context).takeIf { it.isFile }
                        ?.readBytes() ?: ByteArray(0)
                    zip.putNextEntry(ZipEntry("aliases.tsv"))
                    zip.write(aliases)
                    zip.closeEntry()
                }
            } ?: error("cannot open output stream")
            stats.totalRows
        }
    }

    /**
     * UI bridge: restores a snapshot written by [backupTo]. `merge = true` keeps local rows and
     * only takes the larger count; `merge = false` replaces the table. Returns the number of
     * rows applied and never throws.
     */
    suspend fun restoreFrom(uri: Uri, merge: Boolean = true): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val context = appContext
            var usage: List<UserCandidateRanker.Entry>? = null
            context.contentResolver.openInputStream(uri)?.use { stream ->
                ZipInputStream(BufferedInputStream(stream)).use { zip ->
                    var entry = zip.nextEntry
                    while (entry != null) {
                        if (entry.name == "usage.tsv") {
                            require(usage == null) { "duplicate usage.tsv" }
                            usage = RankingBackupIO.read(zip) { UserCandidateRanker.parseBackup(it) }
                                ?: error("invalid usage.tsv")
                        }
                        zip.closeEntry()
                        entry = zip.nextEntry
                    }
                }
            } ?: error("cannot open input stream")
            val rows = usage ?: error("missing usage.tsv")
            val ranker = UserCandidateRanker.get(context)
            val changed = if (merge) ranker.merge(rows) else ranker.replaceAll(rows)
            ranker.flushChecked()
            changed
        }
    }
}
