/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

/**
 * T7 timing helpers. Deliberately pure and clock-injected so the rules can be unit tested
 * without a device or Android framework.
 */
internal object NineKeyBackspaceTiming {
    /** First auto-repeat fires 400 ms after the key went down. */
    const val INITIAL_DELAY_MS = 400L

    /** Every further repeat fires 60 ms after the previous one. */
    const val INTERVAL_MS = 60L
}

/** Remembers the last committed word for three seconds and restores its digit run on undo. */
internal class CommitUndoWindow(private val windowMs: Long = 3000L) {
    private var text: String? = null
    private var digits: String = ""
    private var committedAtMs: Long = 0L

    val isArmed: Boolean get() = text != null

    fun record(text: String, digits: String, nowMs: Long) {
        if (text.isEmpty()) {
            clear()
            return
        }
        this.text = text
        this.digits = digits
        this.committedAtMs = nowMs
    }

    /** Returns the committed word when still inside the window; consumes the entry either way. */
    fun take(nowMs: Long): String? {
        val remembered = text ?: return null
        val at = committedAtMs
        clear()
        if (nowMs < at) return null
        if (nowMs - at > windowMs) return null
        return remembered
    }

    /** Digit run that was active when [take] last restored an entry. */
    fun digitsForUndo(): String = digits

    /** Like [take] but also returns the digit run captured at commit time. */
    fun takeUndo(nowMs: Long): Pair<String, String>? {
        val remembered = text ?: return null
        val rememberedDigits = digits
        val at = committedAtMs
        clear()
        if (nowMs < at) return null
        if (nowMs - at > windowMs) return null
        return remembered to rememberedDigits
    }

    fun clear() {
        text = null
        digits = ""
        committedAtMs = 0L
    }
}
