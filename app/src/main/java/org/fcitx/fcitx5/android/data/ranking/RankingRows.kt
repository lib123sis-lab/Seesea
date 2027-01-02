/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.data.ranking

import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker.Entry
import org.fcitx.fcitx5.android.data.ranking.LearnedWordIndex.Key
import org.fcitx.fcitx5.android.data.ranking.LearnedWordIndex.Row
import org.fcitx.fcitx5.android.data.ranking.LearningTableCodec.cleanWord

/**
 * Apply validated rows under the ranker's lock. Imports keep the original selection counters
 * on existing rows. Replacing a dictionary clears them along with the old rows.
 */
internal object RankingRows {
    private inline fun visit(
        entries: List<Entry>, normalize: (String) -> String, accept: (Key, Entry) -> Unit
    ) {
        for (entry in entries) {
            val code = normalize(entry.code)
            val word = cleanWord(entry.word) ?: continue
            if (code.isEmpty() || !entry.count.isFinite() || entry.count <= 0 || entry.lastUsedMs < 0) continue
            accept(Key(code, word), entry)
        }
    }

    fun merge(index: LearnedWordIndex, entries: List<Entry>, sum: Boolean, normalize: (String) -> String): Int {
        var changed = 0
        visit(entries, normalize) { key, entry ->
            val row = index.rows[key]
            val count = if (sum) ((row?.count ?: 0.0) + entry.count).coerceAtMost(LearningRecords.MAX_COUNT)
                else maxOf(row?.count ?: 0.0, entry.count)
            if (row == null) {
                index.addRowLocked(key, Row(count, entry.lastUsedMs))
            } else {
                val used = maxOf(row.lastUsedMs, entry.lastUsedMs)
                if (count == row.count && used == row.lastUsedMs) return@visit
                row.count = count
                row.lastUsedMs = used
            }
            changed++
        }
        return changed
    }

    fun edit(
        index: LearnedWordIndex, entries: List<Entry>, forget: Set<Pair<String, String>>?,
        ignored: MutableMap<Key, Int>, normalize: (String) -> String
    ): Int {
        if (forget == null) {
            index.clear()
            ignored.clear()
        } else for ((code, word) in forget) {
            val key = Key(normalize(code), cleanWord(word) ?: continue)
            index.removeRowLocked(key)
            ignored.remove(key)
        }
        var added = 0
        visit(entries, normalize) { key, entry ->
            if (forget != null) ignored.remove(key)
            val existing = index.rows[key]
            if (existing == null) {
                index.addRowLocked(key, Row(entry.count, entry.lastUsedMs))
                added++
            } else {
                existing.count = if (forget == null) maxOf(existing.count, entry.count) else entry.count
                existing.lastUsedMs = if (forget == null) maxOf(existing.lastUsedMs, entry.lastUsedMs) else entry.lastUsedMs
            }
        }
        return added
    }
}
