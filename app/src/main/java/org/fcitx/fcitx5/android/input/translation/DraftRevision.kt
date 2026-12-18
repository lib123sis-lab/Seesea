// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

/** A key dispatch, cursor move and preedit refresh may all describe the same draft. */
internal class DraftRevision {
    private var last: String? = null
    private var direction = 0L
    private var editedAt = 0L
    private var rapid = false

    fun changed(text: CharSequence, from: Int, to: Int, now: Long): Boolean {
        val next = (from.toLong() shl 32) or (to.toLong() and 0xffffffffL)
        if (next == direction && last?.contentEquals(text) == true) return false
        rapid = last != null && next == direction && now - editedAt in 0L..160L
        editedAt = now
        direction = next
        last = text.toString()
        return true
    }

    fun pause(conserving: Boolean): Long {
        val value = last.orEmpty()
        return when {
            conserving -> 950L
            value.lastOrNull()?.let { it in "。！？!?；;\n" } == true || value.endsWith(". ") -> 120L
            value.length > 100 -> 650L
            rapid -> 540L
            else -> 420L
        }
    }
}
