/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.clipboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.util.Log

/**
 * Best-effort clipboard protection: mark what this app copies as sensitive so the system hides
 * previews. Android may still allow a focused app to read the clipboard; this reduces, but cannot
 * eliminate, exposure.
 *
 * §19: the app must never erase the system clipboard. The old "keep clipboard for" expiry
 * (`ClipboardManager.clearPrimaryClip` after a delay) is deliberately gone; only the app's own
 * history has a retention period (see [ClipboardManager.retentionHours]).
 */
object ClipboardGuard {
    private const val TAG = "ClipboardGuard"
    private const val PREFS = "clipboard_guard"
    private const val KEY_SENSITIVE = "sensitive_marking"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun sensitiveMarking(context: Context): Boolean = prefs(context).getBoolean(KEY_SENSITIVE, true)

    fun setSensitiveMarking(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean(KEY_SENSITIVE, enabled).apply()

    fun setPrimaryClip(context: Context, clip: ClipData) {
        trySetPrimaryClip(context, clip)
    }

    internal fun trySetPrimaryClip(context: Context, clip: ClipData): Boolean {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && sensitiveMarking(context)) {
            val extras = clip.description.extras ?: PersistableBundle()
            extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            clip.description.extras = extras
        }
        val written = runCatching { manager.setPrimaryClip(clip) }.isSuccess
        // §19: never schedule clearPrimaryClip or overwrite the clip after a delay. The log line
        // records the copy (never the content) so device tests can show the clearing is gone.
        Log.i(TAG, "system clipboard written=$written; auto-clear disabled")
        return written
    }
}
