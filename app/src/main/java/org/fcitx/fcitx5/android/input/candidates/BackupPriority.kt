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
    // intact and require at least one useful backup before trimming the strip.
    fun compoundSlots(code: String, words: Array<String>, verified: Collection<String>,
                      protected: (Int) -> Boolean, reading: (String) -> String?,
                      attested: (String) -> Boolean): List<Int>? {
        if (words.size < 3 || code.length !in 5..24 || words[0].length !in 3..5 ||
            words[0] !in verified || code.any { it !in 'a'..'z' }) return null
        val head = words[0]
        val end = minOf(words.size, 6)
        if ((1 until end).none {
                val w = words[it]
                w.length in 1 until head.length && (head.startsWith(w) ||
                    (w.length >= 2 && reading(w)?.replace("'", "")?.let { p ->
                        p.isNotEmpty() && code.startsWith(p)
                    } == true))
            }) return null
        val keep = words.indices.filter { i ->
            val w = words[i]
            when {
                i == 0 || i >= end || w.length !in 2..head.length || w in verified ||
                    head.startsWith(w) || w.any { it !in '㐀'..'鿿' } || protected(i) -> true
                w.length == head.length -> attested(w)
                else -> reading(w)?.replace("'", "")?.let { code.startsWith(it) } ?: true
            }
        }
        return keep.takeIf { it.size < words.size }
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
