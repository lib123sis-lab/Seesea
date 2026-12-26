// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

/** Stable partition of selectable slots, leaving pins and non-text actions in place.
 * Returns source positions, never text-based indices. No movement across page boundaries. */
internal object BackupPriority {
    /** If the focused strip lost its stem, reuse the current engine ticket.
     * Never synthesize a partial selection from the winner's text. */
    fun stemTicket(head: String, words: Array<String>, ids: IntArray, hidden: (String) -> Boolean): Int? {
        if (head.length !in 3..5 || words.size != ids.size) return null
        var best = -1
        for (i in 0 until minOf(24, words.size)) {
            val w = words[i]
            if (ids[i] < 0 || w.length !in 1 until head.length || !head.startsWith(w) ||
                (best >= 0 && words[best].length >= w.length) || hidden(w)) continue
            best = i
            if (w.length == head.length - 1) break
        }
        return best.takeIf { it >= 0 }
    }

    // Run after the optional native stem has been added. Keep the dropdown
    // intact. Only apply these rules after the leading phrase has been verified.
    fun compoundSlots(code: String, words: Array<String>, verified: Collection<String>,
                      protected: (Int) -> Boolean, reading: (String) -> String?,
                      attested: (String) -> Boolean, repairedInitial: Boolean = false): List<Int>? {
        if (words.size < 3 || code.length !in 5..24 || code.any { it !in 'a'..'z' }) return null
        // An impossible leading vowel was transposed into a verified full reading.
        // Keep unrelated guesses available in the grid, without fabricated prefixes on the bar.
        if (repairedInitial) {
            val fixed = code[1].toString() + code[0] + code.substring(2)
            return words.indices.filter { i ->
                val word = words[i]
                i == 0 || protected(i) || word.any { it !in '㐀'..'鿿' } || words[0].startsWith(word) ||
                    reading(word)?.replace("'", "")?.replace(" ", "")?.let { it.isNotEmpty() && fixed.startsWith(it) } == true
            }.takeIf { it.size < words.size }
        }
        if (words[0].length !in 2..5 || words[0] !in verified) return null
        val head = words[0]
        val end = minOf(words.size, 6)
        // A confirmed multi-syllable word needs only one single-character
        // fallback on the bar. Leave every other ticket in the expanded snapshot.
        val initial = (1 until end).firstOrNull { words[it].length == 1 && head.startsWith(words[it]) }
            ?: (1 until end).firstOrNull { words[it].length == 1 && words[it][0] in '㐀'..'鿿' }
        val keep = words.indices.filter { i ->
            val w = words[i]
            when {
                i != initial && w.length == 1 && w[0] in '㐀'..'鿿' -> protected(i) || w in verified
                i == 0 || i >= end || w.length < 2 || w in verified ||
                    head.startsWith(w) || w.any { it !in '㐀'..'鿿' } || protected(i) -> true
                w.length > head.length -> reading(w)?.replace("'", "")?.replace(" ", "")?.let {
                    code.startsWith(it) || it.startsWith(code)
                } ?: true
                w.length == head.length -> (head.length == 2 || attested(w)) &&
                    reading(w)?.replace("'", "")?.replace(" ", "")?.let { it == code } != false
                else -> reading(w)?.replace("'", "")?.replace(" ", "")?.let { code.startsWith(it) } ?: true
            }
        }
        // Do not put rejected joins back just to fill the bar. The caller can reuse a
        // live prefix ticket, and the complete candidate page remains available.
        return keep.takeIf { it.size < words.size && (head.length >= 3 || it.size >= 2) }
    }

    // If the rest of this page is weak, end it on a useful choice. Change the
    // page size rather than slicing tickets away, so every subsequent page is reachable.
    inline fun segmentCapacity(capacity: Int, size: Int, weak: (Int) -> Boolean): Int {
        val end = minOf(size, capacity)
        if (end < 3) return capacity
        var last = end
        while (last > 2 && weak(last - 1)) last--
        return if (last < end && !weak(1)) last else capacity
    }

    inline fun order(size: Int, eligible: (Int) -> Boolean, defer: (Int) -> Boolean): IntArray? {
        var slots: IntArray? = null
        var delayed: BooleanArray? = null
        var count = 0
        var lastNormal = -1
        for (i in 0 until size) {
            if (slots == null && !defer(i)) continue
            if (!eligible(i)) continue
            if (slots == null) {
                slots = IntArray(size - i)
                delayed = BooleanArray(size - i)
                delayed[0] = true
            } else if (defer(i)) {
                delayed!![count] = true
            } else lastNormal = count
            slots[count++] = i
        }
        if (lastNormal < 0 || slots == null || delayed == null) return null
        val result = IntArray(size) { it }
        var out = 0
        for (i in 0..lastNormal) if (!delayed[i]) result[slots[out++]] = slots[i]
        for (i in 0..lastNormal) if (delayed[i]) result[slots[out++]] = slots[i]
        return result
    }
}
