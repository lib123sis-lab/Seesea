// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import android.content.Context
import android.net.Uri

/** User preferences for periodic user data exports. */
object AutoExportPrefs {
    private const val FILE = "auto-export"
    private const val ENABLED = "enabled"
    private const val PERIOD = "period"
    private const val RETENTION_DAYS = "retention_days"
    private const val LAST_RUN = "last_run"
    private const val AUTO_CLEAN = "auto_clean"
    private const val CUSTOM_DIR = "custom_dir"
    private const val LAST_WRITE_ERROR = "last_write_error"
    private const val CLEANUP_INTERVAL_DAYS = "cleanup_interval_days"
    private const val CLEANUP_SCOPES = "cleanup_scopes"
    private const val CLEANUP_LAST_RUN = "cleanup_last_run"

    enum class Period(val days: Int) {
        DAILY(1),
        WEEKLY(7),
        MONTHLY(30)
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun enabled(context: Context) = prefs(context).getBoolean(ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(ENABLED, enabled).apply()
    }

    fun period(context: Context): Period {
        val raw = prefs(context).getString(PERIOD, null) ?: return Period.WEEKLY
        return runCatching { Period.valueOf(raw) }.getOrDefault(Period.WEEKLY)
    }

    fun setPeriod(context: Context, period: Period) {
        prefs(context).edit().putString(PERIOD, period.name).apply()
    }

    fun retentionDays(context: Context) =
        prefs(context).getInt(RETENTION_DAYS, 7).coerceIn(1, 365)

    fun setRetentionDays(context: Context, days: Int) {
        prefs(context).edit().putInt(RETENTION_DAYS, days.coerceIn(1, 365)).apply()
    }

    fun lastRun(context: Context) = prefs(context).getLong(LAST_RUN, 0L)

    fun setLastRun(context: Context, at: Long) {
        prefs(context).edit().putLong(LAST_RUN, at).apply()
    }

    /** Automatic cleanup of re-creatable caches is on unless the user turns it off. */
    fun autoClean(context: Context) = prefs(context).getBoolean(AUTO_CLEAN, true)

    fun setAutoClean(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(AUTO_CLEAN, enabled).apply()
    }

    /**
     * Optional user-selected SAF folder for automatic exports. Null means the default
     * Download/Seesea folder, or app storage on legacy devices without a write grant.
     */
    fun customDirectory(context: Context): Uri? = prefs(context)
        .getString(CUSTOM_DIR, null)
        ?.let { runCatching { Uri.parse(it) }.getOrNull() }

    fun setCustomDirectory(context: Context, uri: Uri?) {
        prefs(context).edit().apply {
            if (uri == null) remove(CUSTOM_DIR) else putString(CUSTOM_DIR, uri.toString())
        }.apply()
    }

    /** Last failure to write into the custom folder, so the settings page can show it. */
    fun lastWriteError(context: Context): String? =
        prefs(context).getString(LAST_WRITE_ERROR, null)

    fun setLastWriteError(context: Context, message: String?) {
        prefs(context).edit().apply {
            if (message == null) remove(LAST_WRITE_ERROR) else putString(LAST_WRITE_ERROR, message)
        }.apply()
    }

    /** Days between scheduled cleanups of re-creatable data (1 = daily). */
    fun cleanupIntervalDays(context: Context) =
        prefs(context).getInt(CLEANUP_INTERVAL_DAYS, 7).coerceIn(1, 90)

    fun setCleanupIntervalDays(context: Context, days: Int) {
        prefs(context).edit().putInt(CLEANUP_INTERVAL_DAYS, days.coerceIn(1, 90)).apply()
    }

    /** Bit mask of [AutoCleanup] scopes; all scopes are selected until the user customizes it. */
    fun cleanupScopes(context: Context) =
        prefs(context).getInt(CLEANUP_SCOPES, AutoCleanup.ALL_SCOPES) and AutoCleanup.ALL_SCOPES

    fun setCleanupScopes(context: Context, scopes: Int) {
        prefs(context).edit()
            .putInt(CLEANUP_SCOPES, scopes and AutoCleanup.ALL_SCOPES)
            .apply()
    }

    fun cleanupLastRun(context: Context) = prefs(context).getLong(CLEANUP_LAST_RUN, 0L)

    fun setCleanupLastRun(context: Context, at: Long) {
        prefs(context).edit().putLong(CLEANUP_LAST_RUN, at).apply()
    }
}
