// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

/** Per open pad, with no saved points or cross-editor timing profile. */
internal object KeyboardInkTiming {
    fun combine(whole: List<String>, phrases: List<String>, personal: (String) -> Boolean): List<String> {
        val pool = (whole.take(3) + phrases.take(3)).distinct()
        return (whole.take(1) + pool.filter(personal) + pool + whole + phrases).distinct()
    }

    fun settle(times: List<LongArray>): Long {
        val gaps = times.takeLast(7).zipWithNext { a, b ->
            (b.firstOrNull() ?: 0L) - (a.lastOrNull() ?: 0L)
        }.filter { it in 25L..1500L }.sorted()
        if (gaps.size < 2) return 550L
        return (gaps[gaps.size / 2] * 2 + 150L).coerceIn(550L, 1100L)
    }
    fun preview(strokes: Int, constrained: Boolean) = !constrained && strokes in 2..50
}
