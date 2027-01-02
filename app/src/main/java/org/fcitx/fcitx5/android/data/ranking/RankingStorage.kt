/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.data.ranking

import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker.Companion.MAX_IMPORT_ROWS
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker.Entry
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker.FileStorage
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker.Storage
import org.fcitx.fcitx5.android.data.ranking.LearnedWordIndex.Key
import org.fcitx.fcitx5.android.data.ranking.LearnedWordIndex.Row
import org.fcitx.fcitx5.android.data.ranking.LearningTableCodec.SkipRow
import org.fcitx.fcitx5.android.data.ranking.LearningTableCodec.cleanWord

internal object RankingStorage {
    private fun Storage.forEachLine(block: (String) -> Unit) {
        if (this is FileStorage) disk.forEachLine(block) else read()?.lineSequence()?.forEach(block)
    }

    fun load(
        storage: Storage, skipStorage: Storage?, selectionStorage: Storage?,
        index: LearnedWordIndex, skips: MutableMap<Key, SkipRow>,
        codeOf: (String?) -> String, trimSkipsLocked: () -> Unit,
        setTapsLocked: (Key, Row, Int, Long) -> Unit
    ) {
        val rows = index.rows
        storage.forEachLine { line ->
            val (key, row) = LearningTableCodec.parse(line) ?: return@forEachLine
            val existing = rows[key]
            if (existing == null) index.addRowLocked(key, row) else {
                existing.count += row.count
                existing.lastUsedMs = maxOf(existing.lastUsedMs, row.lastUsedMs)
            }
        }
        loadSkipsLocked(skipStorage, skips, codeOf, trimSkipsLocked)
        // A stale sidecar must never resurrect a removed or replaced usage row.
        selectionStorage?.forEachLine { line ->
            val columns = line.split('\t')
            if (columns.size !in 4..5) return@forEachLine
            val key = Key(columns[0], columns[1])
            val row = rows[key] ?: return@forEachLine
            if (columns[3].toLongOrNull() != row.lastUsedMs) return@forEachLine
            val at = if (columns.size == 4) row.lastUsedMs else columns[4].toLongOrNull() ?: return@forEachLine
            val taps = columns[2].toIntOrNull()?.takeIf { it in 1..255 } ?: return@forEachLine
            if (at >= 0) setTapsLocked(key, row, taps, at)
        }
    }

    private fun loadSkipsLocked(skipStorage: Storage?, skips: MutableMap<Key, SkipRow>,
        codeOf: (String?) -> String, trimSkipsLocked: () -> Unit) {
        val raw = skipStorage?.read() ?: return
        for (line in raw.lineSequence()) {
            val trimmed = line.trimEnd('\r')
            if (trimmed.isEmpty()) continue
            val parts = trimmed.split('\t')
            if (parts.size != 4) continue
            val code = codeOf(parts[0])
            val word = cleanWord(parts[1]) ?: continue
            val count = parts[2].toIntOrNull()?.takeIf { it > 0 } ?: continue
            val lastAt = parts[3].toLongOrNull()?.takeIf { it >= 0L } ?: continue
            if (code.isEmpty()) continue
            val key = Key(code, word)
            val existing = skips[key]
            if (existing == null) {
                skips[key] = SkipRow(count, lastAt)
            } else {
                existing.skips += count
                if (lastAt > existing.lastAtMs) existing.lastAtMs = lastAt
            }
        }
        trimSkipsLocked()
    }

    fun serializeSelections(snapshot: Map<Key, Row>): String = buildString {
        for ((key, row) in snapshot) if (row.taps > 0) {
            append(key.code).append('\t').append(key.word).append('\t')
            append(row.taps).append('\t').append(row.lastUsedMs).append('\t').append(row.lastTapMs).append('\n')
        }
    }

    internal fun parseBackup(lines: Sequence<String>): List<Entry>? {
        val parsed = LinkedHashMap<Key, Entry>()
        for (line in lines) {
            val trimmed = line.trimEnd('\r')
            if (trimmed.isEmpty()) continue
            val (key, row) = LearningTableCodec.parse(trimmed) ?: return null
            val previous = parsed[key]
            parsed[key] = Entry(key.code, key.word, maxOf(previous?.count ?: 0.0, row.count),
                maxOf(previous?.lastUsedMs ?: 0L, row.lastUsedMs))
            if (parsed.size > MAX_IMPORT_ROWS) return null
        }
        return parsed.values.toList()
    }
}
