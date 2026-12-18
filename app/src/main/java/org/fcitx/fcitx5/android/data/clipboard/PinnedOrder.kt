// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.clipboard

internal object PinnedOrder {
    /** Keep unloaded pages and concurrent arrivals in place. Ignore stale, partial gestures. */
    fun merge(current: List<Int>, dragged: List<Int>): List<Int>? {
        val affected = dragged.toHashSet()
        if (affected.size != dragged.size || dragged.size < 2) return null
        val loaded = current.filter { it in affected }
        if (loaded.size != dragged.size || loaded == dragged) return null
        val next = dragged.iterator()
        return current.map { if (it in affected) next.next() else it }
    }
}
