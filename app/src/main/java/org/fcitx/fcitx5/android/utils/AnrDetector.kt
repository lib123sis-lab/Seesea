// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.utils

/**
 * Pure timing core for the main-thread watchdog: the caller beats on every frame and the detector
 * reports when the gap exceeded the budget. Kept free of Android types so it can be unit tested.
 */
class AnrDetector(val thresholdMs: Long = 5_000L, private val onStall: (stalledMs: Long) -> Unit = {}) {

    private var lastBeat = 0L
    private var started = false
    private var reported = false

    fun beat(nowMs: Long) {
        if (!started) {
            started = true
            lastBeat = nowMs
            return
        }
        val stalled = nowMs - lastBeat
        if (stalled >= thresholdMs && !reported) {
            reported = true
            onStall(stalled)
        }
        if (stalled < thresholdMs) reported = false
        lastBeat = nowMs
    }

    fun reset() {
        started = false
        reported = false
    }
}