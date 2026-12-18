/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

/**
 * PLAN3 #24: undo the digit run that a backspace or a swipe-to-clear just dropped.
 *
 * Nine-key users build long runs by pressing 2..9; clearing one is destructive (the local strip
 * disappears and any word they were aiming at is gone). The keyboard keeps the last cleared run
 * here for a short window and restores it on the next backspace at an empty buffer.
 *
 * Deliberately pure and clock-injected: tests drive [remember]/[take] with fake timestamps and
 * no Android class is involved.
 */
internal class NineKeyUndo(private val windowMs: Long = DEFAULT_WINDOW_MS) {

    private var digits: String? = null
    private var rememberedAtMs: Long = 0L

    val isArmed: Boolean get() = digits != null

    /** Keep [digits] as the value a subsequent backspace may restore. Empty input disarms. */
    fun remember(digits: String, nowMs: Long) {
        if (digits.isEmpty()) {
            clear()
            return
        }
        this.digits = digits
        this.rememberedAtMs = nowMs
    }

    /**
     * Consume the remembered run if it is still inside the undo window. Returns `null` when
     * nothing was remembered or the window has passed (the entry is dropped either way, so an
     * undo can only happen once).
     */
    fun take(nowMs: Long): String? {
        val remembered = digits ?: return null
        clear()
        // A clock that jumped backwards must not resurrect an old run; treat it as expired.
        if (nowMs < rememberedAtMs) return null
        if (nowMs - rememberedAtMs > windowMs) return null
        return remembered
    }

    fun clear() {
        digits = null
        rememberedAtMs = 0L
    }

    companion object {
        const val DEFAULT_WINDOW_MS = 4_000L
    }
}
