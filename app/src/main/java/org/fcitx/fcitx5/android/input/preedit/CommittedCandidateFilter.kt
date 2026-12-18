/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.preedit

/**
 * One-shot filter for the word that was just committed.
 *
 * After a candidate is committed, the engine may still publish one stale candidate frame for the
 * same composition. The strip would then show the word the user just accepted (often as the first
 * chip). [record] is called from `FcitxInputMethodService.commitText`; the strip consumes the word
 * on its next render and drops it from that single frame only.
 *
 * This is intentionally not a second state machine: the time window is short and the value is
 * consumed on first use, so a later composition with the same text is unaffected.
 */
object CommittedCandidateFilter {
    private const val WINDOW_MS = 1_500L

    @Volatile
    private var word: String? = null

    @Volatile
    private var recordedAt: Long = 0L

    fun record(committed: String, now: Long = System.currentTimeMillis()) {
        val text = committed.trim()
        if (text.isEmpty()) return
        word = text
        recordedAt = now
    }

    /** Returns the committed word at most once, and only inside the short stale-frame window. */
    fun consume(now: Long = System.currentTimeMillis()): String? {
        val pending = word ?: return null
        word = null
        return if (now - recordedAt in 0..WINDOW_MS) pending else null
    }

    fun clear() {
        word = null
        recordedAt = 0L
    }
}
