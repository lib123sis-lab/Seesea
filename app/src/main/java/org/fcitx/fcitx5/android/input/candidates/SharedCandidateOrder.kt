// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

/** Only rank within the same evidence tier. Never permute tickets, pins or selected readings. */
internal object SharedCandidateOrder {
    // When every visible abbreviation is mixed, reserve the last free
    // slot for one attested pure initial. Keep explicit priorities and leaders.
    fun reserveInitial(
        words: List<String>, initials: List<Pair<String, String>>, slots: Int, protected: Int, scores: Map<String, Int> = emptyMap()
    ): List<String> {
        if (initials.isEmpty() || slots <= maxOf(1, protected) || words.size < slots) return words
        val length = initials.first().first.length
        for (n in 0 until slots) if (words[n].length == length) return words
        // Compare a bounded number of genuine initial matches. A low-frequency
        // first row should not hide a stronger spelling from the same bucket.
        var target = initials.first().first
        var score = scores[target] ?: 0
        for (i in 1 until minOf(8, initials.size)) {
            val word = initials[i].first
            val weight = scores[word] ?: 0
            if (weight > score) {
                target = word
                score = weight
            }
        }
        val displaced = words[slots - 1]
        if ((scores[displaced] ?: 0) > score) return words
        return words.toMutableList().apply {
            remove(target)
            add(slots - 1, target)
        }
    }

    /** Keep the leader and explicit priorities. Compare only attested abbreviations,
     * bringing strong entries beyond the short lookup quota into the visible page. */
    fun numericAlternatives(
        ranked: List<String>, initials: List<Pair<String, String>>, scores: Map<String, Int>,
        protected: Int
    ): List<String> {
        if (ranked.isEmpty() || scores.isEmpty() || initials.isEmpty() || protected >= 5) return ranked
        val rows = LinkedHashSet(ranked)
        for ((word, _) in initials.take(24)) rows.add(word)
        val keep = ranked.take(maxOf(1, protected))
        rows.removeAll(keep.toSet())
        val best = rows.sortedByDescending { scores[it] ?: 0 }.take(5 - keep.size)
        return (keep + best + ranked).distinct()
    }

    fun supplement(primary: List<String>, other: List<String>, scores: Map<String, Int>): List<String> {
        if (other.isEmpty()) return primary
        val additional = other.filterNot(primary::contains).distinct()
        if (additional.isEmpty()) return primary
        return primary + if (additional.size == 1 || scores.isEmpty()) additional
            else additional.sortedByDescending { scores[it] ?: 0 }
    }

    fun exact(words: List<String>, scores: Map<String, Int>): List<String> {
        if (words.size < 3 || scores.isEmpty()) return words.take(5)
        return listOf(words.first()) + words.drop(1).sortedByDescending { scores[it] ?: 0 }.take(4)
    }
}
