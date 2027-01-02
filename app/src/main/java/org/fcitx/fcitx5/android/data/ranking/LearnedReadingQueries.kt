/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.data.ranking

import org.fcitx.fcitx5.android.data.ranking.LearnedWordIndex.Key
import org.fcitx.fcitx5.android.data.ranking.LearningTableCodec.SkipRow

/** Read the live index only while holding the owner's lock. Sort detached values after releasing it. */
internal class LearnedReadingQueries(
    private val lock: Any,
    private val index: LearnedWordIndex,
    private val skips: Map<Key, SkipRow>,
    private val clock: () -> Long,
    private val activeSkips: (SkipRow?, Long) -> Int
) {
    private val rows get() = index.rows

    internal fun learnedInitials(
        code: String, readings: List<Pair<String, String>>, excluded: Set<String>
    ): List<String> {
        val now = clock()
        val scored = HashMap<String, Double>()
        synchronized(lock) {
            fun weight(key: Key): Double {
                val row = rows[key] ?: return 0.0
                if (row.count < 2.0) return 0.0
                val ignored = activeSkips(skips[key], now)
                return row.count.coerceAtMost(24.0) / (1.0 + ignored * 0.25)
            }
            for ((word, full) in readings) {
                if (word in excluded) continue
                val direct = weight(Key(code, word)) + 0.55 * weight(Key(full, word))
                // Reuse real selections from other layouts only when no direct record
                // or explicit skip competes. Never count generated aliases twice.
                val score = if (direct == 0.0 && index.repeatedAcrossSpellings(word, now) &&
                    activeSkips(skips[Key(code, word)], now) == 0 &&
                    activeSkips(skips[Key(full, word)], now) == 0) 0.75 else direct
                if (score >= 0.75 && score > (scored[word] ?: 0.0)) scored[word] = score
            }
        }
        // Keep enough alternatives for the expanded grid. The strip takes only its original three.
        return scored.keys.sortedWith(compareByDescending<String> { scored[it] }.thenBy { it }).take(8)
    }

    internal fun confirmedSpelling(code: String, candidates: List<String>): String? {
        return synchronized(lock) {
            val keys = index.keysFor(code) ?: return@synchronized null
            val now = clock()
            var best: String? = null
            var count = 0.0
            var latest = 0L
            for (key in keys) {
                val row = rows[key] ?: continue
                // Aggregate usage also contains imports, joined fragments and aliases.
                // Only real repeated choices may lock out full readings.
                if (row.taps < 2 || key.word !in candidates) continue
                val score = row.count / (1.0 + activeSkips(skips[key], now) * 0.25)
                if (score < 1.5 || score < count) continue
                if (score > count || row.lastUsedMs > latest) {
                    best = key.word
                    count = score
                    latest = row.lastUsedMs
                }
            }
            best
        }
    }

    fun wordsForCode(code: String, limit: Int): List<String> {
        val detached = synchronized(lock) {
            val keys = index.keysFor(code) ?: return emptyList()
            keys.mapNotNull { key ->
                val row = rows[key] ?: return@mapNotNull null
                if (row.count < 0.05) null else Triple(key.word, row.count, row.lastUsedMs)
            }
        }
        return detached.sortedWith(compareByDescending<Triple<String, Double, Long>> { it.second }
            .thenByDescending { it.third }).take(limit).map { it.first }
    }
}
