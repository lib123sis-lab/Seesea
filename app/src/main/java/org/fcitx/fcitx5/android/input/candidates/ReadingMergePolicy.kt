// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

/** Placement rules shared by both keyboards after spelling and context matching. */
internal object ReadingMergePolicy {
    fun merge(
        matches: CommonReadings.Matches,
        original: List<String>,
        protectFirst: Boolean,
        preferMixed: Boolean,
    ): List<String> = with(matches) {
        if (words.isEmpty()) return@with original
        val result = original.toMutableList()
        fun insert(group: List<String>, position: Int, tail: Int = 0) {
            var at = minOf(position, result.size)
            for (word in group) {
                val previous = result.indexOf(word)
                if (previous >= 0) {
                    if (previous < at) continue
                    result.removeAt(previous)
                }
                result.add(at++, word)
                if (at < tail) at = minOf(result.size, tail)
            }
        }
        val preserve = protectFirst || (!contextual && original.firstOrNull()?.let { it in exact } == true)
        insert(exact, if (preserve) 1 else 0)
        val confident = preferMixed && !preserve && exact.isEmpty() && abbreviated.size == 1
        val afterExact = exact.size + if (preserve) 1 else 0
        // Keep the native first page intact for ambiguous edits. Demote extra typo
        // guesses further if a learned or full reading already anchors the list.
        val crowded = original.size >= 5 && original.first().length >= 2
        val shortSlot = when {
            confident || (contextual && !preserve && exact.isEmpty()) -> 0
            exact.isNotEmpty() -> maxOf(5, afterExact)
            else -> maxOf(1, afterExact)
        }
        insert(abbreviated.filterNot { it in exact }, shortSlot)
        // Long strings may only fit two chips. Keep a single plausible correction
        // visible beside the winner instead of hiding it past the measured strip.
        val firstAlternative = if ((alternatives.singleOrNull()?.length ?: 0) >= 3) 1 else 2
        insert(alternatives.filterNot { it in exact || it in abbreviated },
            maxOf(if (exact.isNotEmpty() || (crowded && alternatives.size >= 4)) 5 else firstAlternative,
                exact.size + abbreviated.size + 1), tail = if (exact.isNotEmpty() || protectFirst) 20 else 5)
        result
    }
}
