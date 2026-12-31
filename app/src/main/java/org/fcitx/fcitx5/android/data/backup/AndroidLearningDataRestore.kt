/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */

package org.fcitx.fcitx5.android.data.backup

import org.fcitx.fcitx5.android.data.ranking.RankingFeedback
import org.fcitx.fcitx5.android.data.ranking.RankingBackupIO

import android.content.Context
import org.fcitx.fcitx5.android.data.ranking.LearningRecords
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker
import java.io.File

/**
 * Restores the learning records that are not part of the native learning state:
 * the nine-key pinned candidates, the nine-key segmentation locks and the user candidate
 * ranking table (`filesDir/user-ranking/usage.tsv`, [BackupRoot.USER_RANKING]).
 *
 * Everything is merged instead of replaced: a restore never discards usage that happened on
 * this device after the backup was made. For `usage.tsv` the same `(code, word)` keeps the
 * larger count and the newer timestamp.
 */
object AndroidLearningDataRestore {
    private const val INPUT_TOOLS = "input-tools"
    private const val PINNED = "nine_key_pinned_candidates"
    private const val SEGMENTATION = "nine-key-segmentation"
    private const val LOCKS = "locks"

    private const val MAX_PINNED_CODES = 120
    private const val MAX_WORDS_PER_CODE = 8
    private const val MAX_LOCKS = 200
    private const val MAX_PAYLOAD_BYTES = UserCandidateRanker.MAX_IMPORT_BYTES

    class Plan internal constructor(
        internal val pinned: String?,
        internal val locks: String?,
        internal val entries: List<UserCandidateRanker.Entry>,
        internal val summedCounts: Boolean,
        internal val feedback: RankingFeedback? = null,
    )

    internal fun plan(backup: InspectedBackup, preferences: Map<String, Map<String, Any>>?): Plan {
        // The settings snapshot has already passed the same pinned-word and lock validators.
        val pinned = preferences?.get(INPUT_TOOLS)?.get(PINNED) as? String
        val locks = preferences?.get(SEGMENTATION)?.get(LOCKS) as? String
        val entry = backup.manifest.entries.firstOrNull { it.root == BackupRoot.USER_RANKING && it.path == "usage.tsv" }
        val entries = if (entry == null) {
            emptyList()
        } else {
            val file = requireNotNull(backup.files["entries/user-ranking/usage.tsv"]) { "学习记录缺失" }
            require(file.isFile && file.canonicalFile == file.absoluteFile &&
                file.length() <= MAX_PAYLOAD_BYTES) { "学习记录文件不合法" }
            file.inputStream().use { input -> RankingBackupIO.read(input) { UserCandidateRanker.parseBackup(it) } }
                ?: throw IllegalArgumentException("学习记录格式不合法")
        }
        val metaFile = backup.manifest.entries.firstOrNull {
            it.root == BackupRoot.USER_RANKING && it.path == "learning-meta.json"
        }?.let { backup.files["entries/user-ranking/learning-meta.json"] }
        val meta = metaFile?.takeIf { it.isFile && it.length() <= BackupRanking.limit("learning-meta.json") }?.let {
            LearningRecords.parseMeta(it.readText(Charsets.UTF_8))
        }
        require(pinned != null || locks != null || entry != null) { "备份不含学习记录" }
        fun feedbackFile(name: String): File? {
            if (backup.manifest.entries.none { it.root == BackupRoot.USER_RANKING && it.path == name }) return null
            val file = requireNotNull(backup.files["entries/user-ranking/$name"])
            require(file.isFile && file.canonicalFile == file.absoluteFile && file.length() <= BackupRanking.limit(name))
            return file
        }
        val taps = feedbackFile(RankingFeedback.SELECTIONS)
        val passes = feedbackFile(RankingFeedback.SKIPS)
        val feedback = if (taps == null && passes == null) null else {
            require(entry != null && taps != null && passes != null)
            taps.inputStream().use { tapStream ->
                RankingBackupIO.read(tapStream) { tapLines ->
                    passes.inputStream().use { passStream ->
                        RankingBackupIO.read(passStream) { passLines ->
                            RankingFeedback.parse(entries, tapLines, passLines)
                        }
                    }
                }
            }
        }
        // A snapshot can be restored repeatedly. Keep additive semantics only for older exports.
        return Plan(pinned, locks, entries,
            feedback == null && meta?.schemaVersion?.let { it >= LearningRecords.SCHEMA_VERSION } == true,
            feedback)
    }

    /** Merges the plan into the live stores and returns the number of changed rows/stores. */
    fun apply(context: Context, plan: Plan): Int {
        var changed = 0
        val ranker = if (plan.entries.isNotEmpty() || plan.feedback != null)
            UserCandidateRanker.get(context).also { it.requireLoaded() } else null
        if (plan.pinned != null) {
            val store = context.getSharedPreferences(INPUT_TOOLS, Context.MODE_PRIVATE)
            val before = store.getString(PINNED, null).orEmpty()
            val merged = mergePinned(before, plan.pinned)
            if (merged != before) {
                check(store.edit().putString(PINNED, merged).commit())
                changed++
            }
        }
        if (plan.locks != null) {
            val store = context.getSharedPreferences(SEGMENTATION, Context.MODE_PRIVATE)
            val before = store.getString(LOCKS, null).orEmpty()
            val merged = mergeLocks(before, plan.locks)
            if (merged != before) {
                check(store.edit().putString(LOCKS, merged).commit())
                changed++
            }
        }
        if (ranker != null) {
            changed += if (plan.summedCounts) ranker.mergeSummed(plan.entries) else ranker.merge(plan.entries)
            plan.feedback?.let { changed += ranker.mergeFeedback(it) }
            ranker.flushChecked()
            if (plan.entries.isNotEmpty()) org.fcitx.fcitx5.android.data.ranking.LearningAliasStore.refresh(context)
        }
        return changed
    }

    internal fun validPinned(raw: String): Boolean {
        if (raw.isEmpty()) return true
        val lines = raw.lineSequence().filter { it.isNotEmpty() }.toList()
        if (lines.size > MAX_PINNED_CODES) return false
        return lines.all { line ->
            val parts = line.split('\t')
            parts.firstOrNull()?.isNotEmpty() == true && parts.size <= MAX_WORDS_PER_CODE + 1 &&
                parts.drop(1).all { word -> word.isNotEmpty() && word.none(::isControl) }
        }
    }

    internal fun validLocks(raw: String): Boolean {
        if (raw.isEmpty()) return true
        val lines = raw.lineSequence().filter { it.isNotEmpty() }.toList()
        if (lines.size > MAX_LOCKS) return false
        return lines.all { line ->
            val tab = line.indexOf('\t')
            tab in 1 until line.lastIndex && tab == line.lastIndexOf('\t') &&
                line.none { it != '\t' && it.isISOControl() }
        }
    }

    private fun isControl(char: Char): Boolean = char.code < 32 || char.code == 127

    private fun parsePinned(raw: String): LinkedHashMap<String, MutableList<String>> {
        val result = LinkedHashMap<String, MutableList<String>>()
        if (raw.isEmpty()) return result
        for (line in raw.lineSequence()) {
            if (line.isEmpty()) continue
            val parts = line.split('\t')
            val code = parts.firstOrNull()?.takeIf { it.isNotEmpty() } ?: continue
            val words = parts.drop(1).filter { it.isNotEmpty() && !it.any(::isControl) }
                .take(MAX_WORDS_PER_CODE)
            if (words.isNotEmpty()) result[code] = words.toMutableList()
        }
        return result
    }

    private fun encodePinned(all: Map<String, List<String>>): String = buildString {
        all.forEach { (code, words) ->
            if (words.isEmpty()) return@forEach
            if (isNotEmpty()) append('\n')
            append(code)
            words.forEach { append('\t').append(it) }
        }
    }

    internal fun mergePinned(existingRaw: String, incomingRaw: String): String {
        val merged = parsePinned(existingRaw)
        for ((code, words) in parsePinned(incomingRaw)) {
            val target = merged.getOrPut(code) { mutableListOf() }
            for (word in words) {
                if (word !in target && target.size < MAX_WORDS_PER_CODE) target += word
            }
        }
        while (merged.size > MAX_PINNED_CODES) merged.remove(merged.keys.first())
        return encodePinned(merged)
    }

    private fun parseLocks(raw: String): LinkedHashMap<String, String> {
        val result = LinkedHashMap<String, String>()
        if (raw.isEmpty()) return result
        for (line in raw.lineSequence()) {
            if (line.isEmpty()) continue
            val tab = line.indexOf('\t')
            if (tab <= 0 || tab == line.lastIndex) continue
            result[line.substring(0, tab)] = line.substring(tab + 1)
        }
        return result
    }

    private fun encodeLocks(all: Map<String, String>): String = buildString {
        all.forEach { (code, initials) ->
            if (isNotEmpty()) append('\n')
            append(code).append('\t').append(initials)
        }
    }

    internal fun mergeLocks(existingRaw: String, incomingRaw: String): String {
        val merged = parseLocks(existingRaw)
        // Incoming rows win for the same code: the backup describes the user's locked split.
        for ((code, initials) in parseLocks(incomingRaw)) {
            // Re-insert so an updated lock becomes the most recent entry (LRU eviction).
            merged.remove(code)
            merged[code] = initials
        }
        while (merged.size > MAX_LOCKS) {
            val eldest = merged.keys.firstOrNull() ?: break
            merged.remove(eldest)
        }
        return encodeLocks(merged)
    }
}
