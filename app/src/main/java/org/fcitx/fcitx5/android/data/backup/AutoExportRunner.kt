// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import android.content.Context
import android.net.Uri
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.security.MessageDigest
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import org.fcitx.fcitx5.android.R
import java.io.File

/** Stage privately, then publish to the selected tree or Download/Seesea. */
object AutoExportRunner {
    private const val DAY_MS = 24L * 60L * 60L * 1000L

    /** Automatic exports never run more often than this, even when the job is retried. */
    private const val MIN_INTERVAL_MS = 12L * 60L * 60L * 1000L

    /** Retention bounds for legacy generations only. */
    private const val MAX_BACKUPS = BackupChain.LIMIT
    private const val MAX_TOTAL_BYTES = 200L * 1024L * 1024L

    private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }

    /** Ignore export clocks only. Calibration, user data and version changes must still trigger a snapshot. */
    internal fun contentId(manifest: BackupManifest, archive: File): String {
        val entries = manifest.entries.map { entry ->
            if (entry.root != BackupRoot.USER_RANKING || entry.path != "learning-meta.json") entry
            else ZipFile(archive).use { zip ->
                val path = BackupSchema.name(entry.root, entry.path)
                val metadata = zip.getInputStream(requireNotNull(zip.getEntry(path))).bufferedReader().use { it.readText() }
                val stable = JsonObject(Json.parseToJsonElement(metadata).jsonObject - "exportedAt")
                val bytes = stable.toString().toByteArray()
                entry.copy(bytes = bytes.size.toLong(), sha256 = digest(bytes))
            }
        }.sortedBy { BackupSchema.name(it.root, it.path) }
        val stable = manifest.copy(metadata = manifest.metadata.copy(exportedAt = 0), entries = entries)
        return digest(Json.encodeToString(stable).toByteArray())
    }

    internal fun matchesArchive(context: Context, uri: Uri, length: Long, expected: String): Boolean = runCatching {
        val hash = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(65536)
        var total = 0L
        requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                if (n == 0 || total > length) return false
                hash.update(buffer, 0, n)
            }
        }
        total == length && hash.digest().joinToString("") { "%02x".format(it) } == expected
    }.getOrDefault(false)

    fun autoExportDirectory(context: Context): File {
        val external = context.getExternalFilesDir(null) ?: context.filesDir
        return File(external, "backups/auto")
    }

    /** The schedule controls when to export. AndroidBackupCatalog owns the shared payload. */
    @Synchronized
    fun run(context: Context) {
        val app = context.applicationContext
        if (!AutoExportPrefs.enabled(app)) return
        val dir = autoExportDirectory(app).apply {
            check(isDirectory || mkdirs()) { "无法创建自动导出目录" }
        }
        val retentionDays = AutoExportPrefs.retentionDays(app)
        // Do not remove the previous local copy until preparation and publication succeed.
        cleanStagingCache(app)
        if (AutoExportPrefs.autoClean(app)) cleanRecreatableCaches(app)
        val now = System.currentTimeMillis()
        val last = AutoExportPrefs.lastRun(app)
        val newestArchive = newestArchiveTime(dir)
        val reference = maxOf(last.takeIf { it <= now } ?: 0L, newestArchive.takeIf { it <= now } ?: 0L)
        val interval = maxOf(AutoExportPrefs.period(app).days * DAY_MS, MIN_INTERVAL_MS)
        if (reference > 0 && now - reference < interval) return
        val tree = AutoExportPrefs.customDirectory(app)
        val privateOnly = tree == null && !AutoExportDownloads.available(app)
        val local = File(dir, BackupSlot.FILE_NAME)
        val record = app.getSharedPreferences("auto-export-checks", Context.MODE_PRIVATE)
        val location = tree?.toString() ?: if (privateOnly) "private" else "downloads"
        runBlocking { AndroidBackupCatalog.prepare(app) }.use { prepared ->
            val archive = prepared.archive
            val id = runCatching { contentId(prepared.manifest, archive) }.getOrNull()
            val lastUri = record.getString("lastUri", null)?.let(Uri::parse)
            if (id != null && record.getString("completeId", null) == id &&
                record.getString("completeLocation", null) == location && lastUri != null &&
                matchesArchive(app, lastUri, record.getLong("lastLength", 0), record.getString("lastHash", null).orEmpty())) {
                AutoExportPrefs.setLastWriteError(app, null)
                AutoExportPrefs.setLastRun(app, now)
                return
            }
            val copied = !privateOnly && runCatching {
                BackupPublication.publish(app, archive, automatic = true)
            }.getOrDefault(false)
            if (!copied) {
                // The fallback must also be independently restorable. Never overwrite
                // a good copy before the replacement has been written and checked.
                val staged = File.createTempFile("export-", ".tmp", dir)
                try {
                    archive.copyTo(staged, overwrite = true)
                    BackupSlot.verify(archive) { staged.inputStream() }
                    android.system.Os.rename(staged.absolutePath, local.absolutePath)
                } finally {
                    staged.delete()
                }
            }
            if (copied || privateOnly) {
                val uri = if (privateOnly) Uri.fromFile(local) else BackupPublication.lastUri(app, tree)
                val (size, sha) = BackupArchive.hash(archive, archive.length())
                record.edit().putString("completeId", id).putString("completeLocation", location)
                    .putString("lastUri", uri?.toString()).putLong("lastLength", size).putString("lastHash", sha).apply()
            }
            AutoExportPrefs.setLastWriteError(app, if (copied || privateOnly) null else
                app.getString(R.string.i18n_settings_auto_export_location_write_failed) + " · backups/auto")
            AutoExportPrefs.setLastRun(app, System.currentTimeMillis())
            prune(dir, retentionDays)
        }
    }

    private fun pruneDownloads(context: Context, days: Int) {
        runCatching { AutoExportDownloads.prune(context, days, MAX_BACKUPS, MAX_TOTAL_BYTES) }
    }

    fun cleanBackups(context: Context) {
        val days = AutoExportPrefs.retentionDays(context)
        prune(autoExportDirectory(context), days)
        pruneDownloads(context, days)
    }

    private fun newestArchiveTime(dir: File): Long = dir.listFiles()
        ?.filter { it.isFile && it.name.endsWith(".zip") }
        ?.maxOfOrNull { it.lastModified() }
        ?: 0L

    private fun prune(dir: File, retentionDays: Int) {
        val cutoff = System.currentTimeMillis() - retentionDays.coerceAtLeast(1) * DAY_MS
        val archives = dir.listFiles()?.filter { it.isFile }?.map { file ->
            BackupChain.Stored(file.name, file.lastModified(), file.length()) { check(file.delete()) }
        } ?: return
        BackupChain.prune(archives, cutoff, MAX_BACKUPS, MAX_TOTAL_BYTES)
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
