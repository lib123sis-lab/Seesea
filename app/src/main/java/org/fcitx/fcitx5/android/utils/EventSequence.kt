// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.utils

/**
 * Detects gaps in engine event numbering so a dropped candidate/panel update can be re-requested.
 * Only monotonic sequences are checked; the first event establishes the baseline.
 */
class EventSequence(private val onGap: (expected: Long, actual: Long) -> Unit = { _, _ -> }) {

    private var last: Long? = null

    fun next(sequence: Long) {
        val previous = last
        if (previous != null && sequence > previous + 1) onGap(previous + 1, sequence)
        if (previous == null || sequence > previous) last = sequence
    }

    fun reset() {
        last = null
    }
}