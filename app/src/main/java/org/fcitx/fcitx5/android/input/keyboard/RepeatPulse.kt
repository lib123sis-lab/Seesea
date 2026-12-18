// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

/** Rate-limit the motor only; the accelerated repeat actions keep their normal cadence. */
internal class RepeatPulse {
    private var next = 0L
    fun allow(nowMs: Long): Boolean {
        if (nowMs < next) return false
        next = nowMs + 70L
        return true
    }
}
