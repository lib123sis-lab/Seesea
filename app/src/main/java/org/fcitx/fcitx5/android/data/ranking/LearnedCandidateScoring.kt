// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.ranking

import org.fcitx.fcitx5.android.data.ranking.LearnedWordIndex.Key
import org.fcitx.fcitx5.android.data.ranking.LearnedWordIndex.Row
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.pow

/** Frequency affects ranking across related codes. Only direct taps reserve exact-code slots. */
internal object LearnedCandidateScoring {
    private const val HOUR_MS = 3_600_000.0
    private const val DAY_MS = 24 * HOUR_MS
    private const val TIER_STEPS = 4.0

    // Writes retain exact counts on the first day. Ranking decays continuously from the last use.
    fun effectiveCount(row: Row, now: Long): Double = decayedCount(row, now, keepFirstDay = true)

    private fun decayedCount(row: Row, now: Long, keepFirstDay: Boolean): Double {
        val days = (now - row.lastUsedMs).coerceAtLeast(0L) / DAY_MS
        if (keepFirstDay && days < 1.0) return row.count
        return row.count * 0.5.pow(days / UserCandidateRanker.DECAY_HALF_LIFE_DAYS)
    }

    class Batch(private val candidates: List<String>, private val now: Long) {
        private class Usage {
            var count = 0.0
            var lastUsed = Long.MIN_VALUE
        }

        private val usage = HashMap<String, Usage>(candidates.size * 2).apply {
            for (word in candidates) getOrPut(word) { Usage() }
        }

        /** Called once under the ranker lock. No mutable rows escape it. */
        fun collect(index: LearnedWordIndex, code: String) {
            for (relatedCode in index.relatedCodesLocked(code)) {
                val keys = index.keysFor(relatedCode) ?: continue
                for (key in keys) {
                    val item = usage[key.word] ?: continue
                    val row = index.rows[key] ?: continue
                    item.count += decayedCount(row, now, keepFirstDay = false)
                    item.lastUsed = maxOf(item.lastUsed, row.lastUsedMs)
                }
            }
        }

        fun boosts() = DoubleArray(candidates.size) { i ->
            val item = usage.getValue(candidates[i])
            if (item.count <= 0.0) return@DoubleArray 0.0
            val last = if (item.lastUsed == Long.MIN_VALUE) now else item.lastUsed
            val ageHours = (now - last).coerceAtLeast(0L) / HOUR_MS
            var score = 1.2 * ln(1.0 + item.count) +
                0.6 * exp(-ageHours / UserCandidateRanker.RECENCY_HALF_LIFE_HOURS)
            if (item.count <= 1.0) score = min(score, UserCandidateRanker.SINGLE_USE_MAX_BOOST)
            score.coerceIn(0.0, UserCandidateRanker.MAX_BOOST)
        }
    }

    fun order(candidates: List<String>, boosts: DoubleArray, baseScores: List<Double>?): List<String> {
        val base = baseScores?.takeIf { it.size == candidates.size }
        val scores = DoubleArray(candidates.size) { i ->
            if (base != null) base[i] + boosts[i] else floor(boosts[i] * TIER_STEPS) / TIER_STEPS
        }
        return candidates.indices
            .sortedWith(compareByDescending<Int> { scores[it] }.thenBy { it })
            .map { candidates[it] }
    }

    /** Direct taps on this exact code own the first two slots, independently of frequency scores. */
    data class SelectionSlots(val first: String?, val visible: String?) {
        fun order(current: List<String>, recalled: List<String> = current): List<String> {
            var words = current
            if (first != null && first !in words && first in recalled) words = words + first
            if (visible != null && visible !in words && visible in recalled) words = words + visible
            val leader = first?.takeIf { it in words }
            val second = visible?.takeIf { it in words }
            if ((leader == null || words.firstOrNull() == leader) &&
                (second == null || words.indexOf(second) <= 1)) return words
            return words.toMutableList().apply {
                if (leader != null) { remove(leader); add(0, leader) }
                if (second != null && indexOf(second) > 1) { remove(second); add(1, second) }
            }
        }
    }

    fun selectionSlots(
        keys: List<Key>, rows: Map<Key, Row>, now: Long, eligible: (String) -> Boolean
    ): SelectionSlots? {
        var first: String? = null
        var visible: String? = null
        var firstTime = Long.MIN_VALUE
        var visibleTime = Long.MIN_VALUE
        for (key in keys) {
            val row = rows[key] ?: continue
            val taps = row.recentTaps(now)
            if (taps <= 0 || !eligible(key.word)) continue
            if (taps >= 2 && row.lastTapMs >= firstTime) {
                firstTime = row.lastTapMs
                first = key.word
            } else if (taps == 1 && row.lastTapMs >= visibleTime) {
                visibleTime = row.lastTapMs
                visible = key.word
            }
        }
        return if (first == null && visible == null) null else SelectionSlots(first, visible)
    }
}
