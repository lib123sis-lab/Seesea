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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Stage privately, then publish to the selected tree or Download/Seesea. */
object AutoExportRunner {
    private const val DAY_MS = 24L * 60L * 60L * 1000L

    /** Automatic exports never run more often than this, even when the job is retried. */
    private const val MIN_INTERVAL_MS = 12L * 60L * 60L * 1000L

    /** Automatic exports keep only the newest few archives, newest first. */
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

    private fun matchesArchive(context: Context, uri: Uri, length: Long, expected: String): Boolean = runCatching {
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

    /**
     * Runs one automatic export unless the last one is recent. Re-downloadable dictionary packs are
     * excluded: their catalogue is already recorded in the app state, so copying tens of megabytes
     * of dictionary binaries into every archive only wastes storage.
     */
    @Synchronized
    fun run(context: Context) {
        val app = context.applicationContext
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
        val location = tree?.toString() ?: if (privateOnly) "private" else "downloads"
        val record = app.getSharedPreferences("auto-export-checks", Context.MODE_PRIVATE)
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(now))
        val age = now - record.getLong("written", 0L)
        val chain = runCatching {
            require(record.getString("location", null) == location && age in 0L until retentionDays * DAY_MS)
            require(tree == null || AutoExportTree.hasWriteGrant(app, tree))
            Json.decodeFromString<List<BackupParent>>(record.getString("chain", null).orEmpty()).also { list ->
                require(list.size in 1..MAX_BACKUPS)
                for (parent in list) {
                    parent.validate()
                    val uri = Uri.parse(requireNotNull(record.getString(parent.sha256, null)))
                    require(matchesArchive(app, uri, parent.length, parent.sha256))
                }
            }
        }.getOrDefault(emptyList())
        val base = chain.firstOrNull()?.name?.removePrefix("fcitx5-auto-")?.removeSuffix(".zip")
        var previous = if (base != null && chain.size < MAX_BACKUPS && stamp > base) runCatching {
            val manifest = Json.decodeFromString<BackupManifest>(record.getString("manifest", null).orEmpty())
            BackupSchema.validate(manifest, app.packageName, Long.MAX_VALUE)
            BackupPrevious(chain.last(), manifest)
        }.getOrNull() else null
        fun prepare(prior: BackupPrevious?) = runBlocking {
            AndroidBackupCatalog.prepare(
                app, setOf(BackupModule.USER_CONTENT, BackupModule.SETTINGS), {},
                AndroidBackupCatalog.sealedSyncSecrets(app),
                includeUserDictionaries = false, previous = prior
            )
        }
        var prepared = prepare(previous)
        try {
            val id = runCatching { contentId(prepared.manifest, prepared.archive) }.getOrNull()
            if (chain.isNotEmpty() && id != null && record.getString("id", null) == id) {
                AutoExportPrefs.setLastWriteError(app, null)
                AutoExportPrefs.setLastRun(app, now)
                return
            }
            if (previous != null && chain.sumOf { it.length } + prepared.archive.length() > MAX_TOTAL_BYTES) {
                prepared.close()
                previous = null
                prepared = prepare(null)
            }
            val suffix = if (previous == null) "" else "-d${chain.size}-$base"
            val archive = File(dir, "fcitx5-auto-$stamp$suffix.zip")
            check(!archive.exists()) { "同名备份已存在，请稍后再试" }
            val staged = File.createTempFile("export-", ".tmp", dir)
            try {
                prepared.archive.copyTo(staged, overwrite = true)
                check(staged.renameTo(archive))
            } finally {
                staged.delete()
            }
            var destination: Uri? = if (privateOnly) Uri.fromFile(archive) else null
            val (bytes, hash) = BackupArchive.hash(prepared.archive, prepared.archive.length())
            fun verify(uri: Uri) {
                check(matchesArchive(app, uri, bytes, hash))
                destination = uri
            }
            val copied = runCatching {
                when {
                    tree != null -> AutoExportTree.write(app, tree, archive, retentionDays, MAX_BACKUPS, MAX_TOTAL_BYTES) { verify(it) }
                    privateOnly -> false
                    else -> AutoExportDownloads.write(app, archive) { verify(it) }
                }
            }.getOrDefault(false)
            if (copied || privateOnly) {
                val next = if (previous == null) emptyList() else chain
                val editor = record.edit()
                if (previous == null) editor.clear()
                val item = BackupParent(archive.name, hash, bytes)
                editor.putString(hash, requireNotNull(destination).toString())
                    .putString("chain", Json.encodeToString(next + item))
                    .putString("manifest", Json.encodeToString(prepared.manifest))
                    .putString("location", location)
                    .putString("id", runCatching { contentId(prepared.manifest, prepared.archive) }.getOrNull())
                    .putLong("written", if (previous == null) now else now - age).apply()
            } else if (previous != null) {
                // A private fallback must remain portable without access to the failed provider.
                archive.delete()
                prepared.close()
                prepared = prepare(null)
                val full = File(dir, "fcitx5-auto-$stamp.zip")
                val temp = File.createTempFile("export-", ".tmp", dir)
                try {
                    prepared.archive.copyTo(temp, overwrite = true)
                    check(!full.exists() && temp.renameTo(full))
                } finally {
                    temp.delete()
                }
            }
            if (copied) {
                archive.delete()
                if (tree == null) pruneDownloads(app, retentionDays)
            }
            AutoExportPrefs.setLastWriteError(app, if (copied || privateOnly) null else
                app.getString(R.string.i18n_settings_auto_export_location_write_failed) + " · backups/auto")
            AutoExportPrefs.setLastRun(app, System.currentTimeMillis())
            prune(dir, retentionDays)
        } finally {
            runCatching { prepared.close() }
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
