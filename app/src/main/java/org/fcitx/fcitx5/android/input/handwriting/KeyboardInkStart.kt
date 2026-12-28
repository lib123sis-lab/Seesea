// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

/** Finger onset only. No timer, key labels, coordinates or cross-editor history. */
internal class KeyboardInkStart {
    private var lastUp = -1L
    private var tracking = false
    private var rapid = false

    fun begin(time: Long) {
        rapid = lastUp >= 0 && time - lastUp in 0L..150L
        tracking = true
    }

    fun finish(time: Long) {
        if (tracking) lastUp = time
        tracking = false
    }

    fun reset() {
        lastUp = -1L
        tracking = false
        rapid = false
    }

    /** Keep ordinary drift with the key. A long, deliberate stroke can take over
     * immediately even within a burst, without delaying tap dispatch. */
    fun ready(dx: Float, dy: Float, elapsed: Long, density: Float, slop: Int): Boolean {
        if (!tracking || elapsed !in 0L until MAX_MS) return false
        val dp = when {
            rapid && elapsed < 45L -> 44f
            rapid -> 32f
            elapsed < 32L -> 24f
            else -> 16f
        }
        val threshold = maxOf(dp * density, slop * 1.5f)
        return dx * dx + dy * dy >= threshold * threshold
    }

    companion object {
        const val MAX_MS = 280L
    }
}
