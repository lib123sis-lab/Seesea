/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.correction

/**
 * P9: frequency decay for personal vocabulary entries.
 *
 * A dictionary that only ever grows turns one-off names into permanent high-frequency candidates.
 * Decay is applied lazily at read time: no background job and no rewrite of the Fcitx dictionary is
 * required, so a crash or an import cannot corrupt the authoritative native data.
 */
internal object UserFrequencyDecay {
    private const val DAY_MILLIS = 24L * 60L * 60L * 1000L

    data class Entry(val word: String, val weight: Double, val lastUsedAt: Long)

    /**
     * Half-life is 30 days by default. Future timestamps are treated as "used now" rather than
     * producing a value above the stored weight.
     */
    fun effective(weight: Double, lastUsedAt: Long, now: Long, halfLifeDays: Double = 30.0): Double {
        if (weight <= 0.0 || !weight.isFinite()) return 0.0
        if (halfLifeDays <= 0.0) return 0.0
        val elapsedDays = ((now - lastUsedAt).coerceAtLeast(0L)).toDouble() / DAY_MILLIS
        return weight * Math.pow(0.5, elapsedDays / halfLifeDays)
    }

    /** Drops entries below [floor], keeps at most [limit] by effective weight (stable by word). */
    fun prune(entries: Collection<Entry>, now: Long, floor: Double = 0.05, limit: Int = 500): List<Entry> {
        if (limit <= 0) return emptyList()
        return entries.asSequence()
            .map { it.copy(weight = effective(it.weight, it.lastUsedAt, now)) }
            .filter { it.weight >= floor }
            .sortedWith(compareByDescending<Entry> { it.weight }.thenBy { it.word })
            .take(limit)
            .toList()
    }
}
