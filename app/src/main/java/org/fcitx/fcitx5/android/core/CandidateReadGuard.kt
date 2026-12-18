package org.fcitx.fcitx5.android.core

/** Bits are non-content diagnostics for a bounded candidate read. */
internal object CandidateReadGuard {
    fun readMask(mode: Int, hasEvent: Boolean, sameEvent: Boolean, eventPanel: String?, client: String, panel: String, offset: Int, limit: Int): Int {
        var mask = 0
        if (mode != 0) mask = mask or 1
        if (!hasEvent) mask = mask or 2
        if (hasEvent && !sameEvent) mask = mask or 4
        if (offset < 0 || limit !in 1..16 || offset > Int.MAX_VALUE - limit) mask = mask or 8
        if (client.isEmpty() && panel.isEmpty()) mask = mask or 16
        if (hasEvent && eventPanel != panel) mask = mask or 32
        return mask
    }
    fun clientMatches(expected: String, current: String) = expected == current
}
