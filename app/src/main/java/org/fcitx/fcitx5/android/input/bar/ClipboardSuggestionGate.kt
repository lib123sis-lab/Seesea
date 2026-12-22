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

    fun matchesField(type: Int, text: String, code: Boolean): Boolean {
        val value = text.trim()
        if (value.isEmpty()) return false
        return when (type and android.text.InputType.TYPE_MASK_CLASS) {
            android.text.InputType.TYPE_CLASS_PHONE -> value.any(Char::isDigit) &&
                value.all { it.isDigit() || it in "+- ()." }
            android.text.InputType.TYPE_CLASS_NUMBER -> code || value.any(Char::isDigit) &&
                value.all { it.isDigit() || it in "+-.," }
            android.text.InputType.TYPE_CLASS_TEXT -> when (type and android.text.InputType.TYPE_MASK_VARIATION) {
                android.text.InputType.TYPE_TEXT_VARIATION_URI -> value.none(Char::isWhitespace) &&
                    (value.contains('.') || value.contains("://"))
                android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                android.text.InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS ->
                    value.none(Char::isWhitespace) && value.count { it == '@' } == 1 &&
                        !value.startsWith('@') && !value.endsWith('@')
                else -> true
            }
            else -> true
        }
    }

    fun accepts(
        offerSession: Long, currentSession: Long,
        offerRevision: Long, currentRevision: Long,
        expiresAt: Long?, now: Long,
        enabled: Boolean, focused: Boolean, password: Boolean,
    ): Boolean = offerSession == currentSession && offerRevision == currentRevision &&
        (expiresAt == null || now < expiresAt) && enabled && focused && !password
}
