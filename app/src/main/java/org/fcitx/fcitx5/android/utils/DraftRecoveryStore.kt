// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.utils

import android.content.Context

/**
 * 117: a tiny, bounded draft slot for an in-progress composition.
 *
 * Android can kill the IME process while an editor still owns the InputConnection. The engine
 * preedit is gone at that point, so the most recent non-empty preedit is stored here and can be
 * offered back by the view layer. Two deliberate limits:
 *  - never store while the editor is a password field;
 *  - never auto-commit on restore (the user may have moved to another field or app).
 *
 * The value expires after [TTL_MILLIS]; callers read it once through [consume] and decide how to
 * present it.
 */
object DraftRecoveryStore {

    private const val PREFS = "draft_recovery"
    private const val KEY_TEXT = "text"
    private const val KEY_SAVED_AT = "saved_at"
    private const val TTL_MILLIS = 10L * 60L * 1000L
    private const val MIN_SAVE_INTERVAL_MILLIS = 2_000L
    private const val MAX_CHARS = 512

    @Volatile
    private var lastSavedText: String? = null

    @Volatile
    private var lastSavedAt: Long = 0L

    /** Stores the current preedit; blank text clears the slot. Sensitive editors clear it too. */
    @JvmStatic
    fun update(context: Context, preedit: String, sensitive: Boolean) {
        if (sensitive) {
            clear(context)
            return
        }
        val text = preedit.take(MAX_CHARS).trimEnd()
        if (text.isEmpty()) {
            clear(context)
            return
        }
        val now = System.currentTimeMillis()
        if (text == lastSavedText && now - lastSavedAt < MIN_SAVE_INTERVAL_MILLIS) return
        lastSavedText = text
        lastSavedAt = now
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_TEXT, text)
            .putLong(KEY_SAVED_AT, now)
            .apply()
    }

    /** Returns the stored draft if it is still fresh, without consuming it. */
    @JvmStatic
    fun peek(context: Context): String? {
        val preferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val text = preferences.getString(KEY_TEXT, null) ?: return null
        val savedAt = preferences.getLong(KEY_SAVED_AT, 0L)
        if (System.currentTimeMillis() - savedAt > TTL_MILLIS) {
            clear(context)
            return null
        }
        return text
    }

    /** Returns and clears the draft; the caller decides whether to show or insert it. */
    @JvmStatic
    fun consume(context: Context): String? {
        val text = peek(context)
        clear(context)
        return text
    }

    @JvmStatic
    fun clear(context: Context) {
        val preferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (lastSavedText == null && !preferences.contains(KEY_TEXT)) return
        lastSavedText = null
        lastSavedAt = 0L
        preferences.edit()
            .remove(KEY_TEXT)
            .remove(KEY_SAVED_AT)
            .apply()
    }
}
