// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.bar

internal object ClipboardSuggestionGate {
    /** Reopening the keyboard never renews an old suggestion. */
    fun remainingMs(seconds: Int, masked: Boolean, copied: Long, now: Long): Long {
        val cap = if (masked) 15_000L else 60_000L
        val duration = if (seconds < 0) cap else minOf(seconds * 1000L, cap)
        if (copied <= 0 || copied > now) return 0L
        return (duration - (now - copied)).coerceAtLeast(0L)
    }

    fun accepts(
        offerSession: Long, currentSession: Long,
        offerRevision: Long, currentRevision: Long,
        expiresAt: Long?, now: Long,
        enabled: Boolean, focused: Boolean, password: Boolean,
    ): Boolean = offerSession == currentSession && offerRevision == currentRevision &&
        (expiresAt == null || now < expiresAt) && enabled && focused && !password
}
