// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import android.content.Context
import kotlinx.coroutines.runBlocking
import org.fcitx.fcitx5.android.R
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Creates one timestamped automatic export in the app-specific external `backups/auto` directory. */
object AutoExportRunner {
    private const val DAY_MS = 24L * 60L * 60L * 1000L

    /** Automatic exports never run more often than this, even when the job is retried. */
    private const val MIN_INTERVAL_MS = 12L * 60L * 60L * 1000L

    /** Automatic exports keep only the newest few archives, newest first. */
    private const val MAX_BACKUPS = 5
    private const val MAX_TOTAL_BYTES = 200L * 1024L * 1024L

    fun autoExportDirectory(context: Context): File {
        val external = context.getExternalFilesDir(null) ?: context.filesDir
        return File(external, "backups/auto")
    }

    /**
     * Runs one automatic export unless the last one is recent. Re-downloadable dictionary packs are
     * excluded: their catalogue is already recorded in the app state, so copying tens of megabytes
     * of dictionary binaries into every archive only wastes storage.
     */
    fun run(context: Context): File? {
        val app = context.applicationContext
        val dir = autoExportDirectory(app).apply {
            check(isDirectory || mkdirs()) { "无法创建自动导出目录" }
        }
        val retentionDays = AutoExportPrefs.retentionDays(app)
        prune(dir, retentionDays)
        cleanStagingCache(app)
        if (AutoExportPrefs.autoClean(app)) cleanRecreatableCaches(app)
        val now = System.currentTimeMillis()
        val last = AutoExportPrefs.lastRun(app)
        val newestArchive = newestArchiveTime(dir)
        val reference = maxOf(last, newestArchive)
        val interval = minOf(AutoExportPrefs.period(app).days * DAY_MS, MIN_INTERVAL_MS)
        if (reference > 0 && now - reference < interval) return null
        val prepared = runBlocking {
            AndroidBackupCatalog.prepare(
                app,
                setOf(BackupModule.USER_CONTENT, BackupModule.SETTINGS),
                {},
                AndroidBackupCatalog.sealedSyncSecrets(app),
                includeUserDictionaries = false
            )
        }
        val destination = try {
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            File(dir, "fcitx5-auto-$stamp.zip").also { target ->
                prepared.archive.copyTo(target, overwrite = true)
            }
        } finally {
            // The archive is complete at this point; a cleanup hiccup must not leave the job in a
            // retry loop that keeps producing new archives.
            runCatching { prepared.close() }
            AutoExportPrefs.setLastRun(app, System.currentTimeMillis())
            prune(dir, retentionDays)
        }
        saveToCustomDirectory(app, destination, retentionDays)
        return destination
    }

    /** Applies the retention policy to the app-private automatic export directory. */
    fun cleanBackups(context: Context) {
        prune(autoExportDirectory(context), AutoExportPrefs.retentionDays(context))
    }

    /**
     * The user-selected folder is the save location: after a successful copy the archive in the
     * app-private directory is removed to avoid keeping two copies. On failure the app-private
     * copy stays as a fallback and the error is surfaced in the auto-export settings page.
     */
    private fun saveToCustomDirectory(context: Context, archive: File, retentionDays: Int) {
        val treeUri = AutoExportPrefs.customDirectory(context) ?: return
        val copied = runCatching {
            AutoExportTree.write(
                context, treeUri, archive, retentionDays, MAX_BACKUPS, MAX_TOTAL_BYTES
            )
        }.getOrDefault(false)
        if (copied) {
            runCatching { archive.delete() }
            AutoExportPrefs.setLastWriteError(context, null)
        } else {
            AutoExportPrefs.setLastWriteError(
                context, context.getString(R.string.i18n_settings_auto_export_location_write_failed)
            )
        }
    }

    private fun newestArchiveTime(dir: File): Long = dir.listFiles()
        ?.filter { it.isFile && it.name.endsWith(".zip") }
        ?.maxOfOrNull { it.lastModified() }
        ?: 0L

    private fun prune(dir: File, retentionDays: Int) {
        val cutoff = System.currentTimeMillis() - retentionDays.coerceAtLeast(1) * DAY_MS
        val archives = dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".zip") }
            ?.sortedByDescending { it.lastModified() }
            ?: return
        var total = 0L
        archives.forEachIndexed { index, file ->
            val tooOld = file.lastModified() < cutoff
            total += file.length()
            val tooMany = index >= MAX_BACKUPS
            val tooLarge = index > 0 && total > MAX_TOTAL_BYTES
            if (tooOld || tooMany || tooLarge) {
                runCatching { file.delete() }
            }
        }
    }

    /** Removes staging directories left behind by interrupted imports/exports. */
    private fun cleanStagingCache(context: Context) {
        val cache = File(context.cacheDir, "modular-backups")
        val cutoff = System.currentTimeMillis() - DAY_MS
        cache.listFiles()
            ?.filter {
                it.isDirectory && it.name.startsWith("fcitx-import-") && it.lastModified() < cutoff
            }
            ?.forEach { dir -> runCatching { dir.deleteRecursively() } }
    }

    /** Re-creatable leftovers: caches older than a day and crash records older than a week. */
    private fun cleanRecreatableCaches(context: Context) {
        AutoCleanup.cleanCache(context, includeFreshStaging = false)
        AutoCleanup.cleanCrashRecords(context)
    }
}
