// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import android.content.Context
import java.io.File

/**
 * Scheduled cleanup of re-creatable app data: leftover export archives, the whole app cache,
 * old crash records and the speech self-test log. The storage attribution page clears the same
 * categories on demand; both paths share this implementation.
 */
object AutoCleanup {
    const val SCOPE_BACKUPS = 1
    const val SCOPE_CACHE = 2
    const val SCOPE_CRASH = 4
    const val SCOPE_VOICE = 8
    const val ALL_SCOPES = SCOPE_BACKUPS or SCOPE_CACHE or SCOPE_CRASH or SCOPE_VOICE

    private const val DAY_MS = 24L * 60L * 60L * 1000L
    private const val CRASH_RETENTION_MS = 7 * DAY_MS

    /** True when automatic cleanup is enabled and the configured interval has elapsed. */
    fun isDue(context: Context): Boolean {
        if (!AutoExportPrefs.autoClean(context)) return false
        val last = AutoExportPrefs.cleanupLastRun(context)
        val interval = AutoExportPrefs.cleanupIntervalDays(context) * DAY_MS
        return last == 0L || System.currentTimeMillis() - last >= interval
    }

    /** Runs the scheduled cleanup on a background thread when the interval has elapsed. */
    fun runIfDueAsync(context: Context) {
        val app = context.applicationContext
        if (!isDue(app)) return
        Thread({ runCatching { runIfDue(app) } }, "auto-cleanup").start()
    }

    fun runIfDue(context: Context) {
        val app = context.applicationContext
        if (!isDue(app)) return
        runCatching { clean(app, AutoExportPrefs.cleanupScopes(app)) }
        AutoExportPrefs.setCleanupLastRun(app, System.currentTimeMillis())
    }

    fun clean(context: Context, scopes: Int, includeFreshStaging: Boolean = true) {
        val app = context.applicationContext
        if (scopes and SCOPE_BACKUPS != 0) AutoExportRunner.cleanBackups(app)
        if (scopes and SCOPE_CACHE != 0) cleanCache(app, includeFreshStaging)
        if (scopes and SCOPE_CRASH != 0) cleanCrashRecords(app)
        if (scopes and SCOPE_VOICE != 0) cleanVoiceUsage(app)
    }

    /**
     * Clears the app cache. Download/import staging folders are transient and go even when fresh
     * (they are re-created by the next download); every other entry has to be older than a day so
     * an in-flight session is not pulled from under its owner.
     */
    fun cleanCache(context: Context, includeFreshStaging: Boolean = true) {
        val cutoff = System.currentTimeMillis() - DAY_MS
        listOfNotNull(context.cacheDir, context.externalCacheDir).forEach { cache ->
            cache.listFiles()?.forEach { child ->
                val staging = child.name == "modular-backups" ||
                    child.name.startsWith("voice-model-download-")
                if ((includeFreshStaging && staging) || child.lastModified() < cutoff) {
                    runCatching { child.deleteRecursively() }
                }
            }
        }
    }

    fun cleanCrashRecords(context: Context) {
        val cutoff = System.currentTimeMillis() - CRASH_RETENTION_MS
        File(context.noBackupFilesDir, "local-crash-records").listFiles()
            ?.filter { it.isFile && it.lastModified() < cutoff }
            ?.forEach { runCatching { it.delete() } }
    }

    fun cleanVoiceUsage(context: Context) {
        runCatching { File(context.filesDir, "voice-selftest.log").delete() }
    }
}
