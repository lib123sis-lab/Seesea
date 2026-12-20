// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

/** Stable partition of selectable slots, leaving pins and non-text actions in place.
 * Returns source positions, never text-based indices. No movement across page boundaries. */
internal object BackupPriority {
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
