// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import java.io.File

internal object AutoExportDownloads {
    const val PATH = "Download/Seesea"
    val automatic = BackupChain.automatic
    fun available(context: Context) = Build.VERSION.SDK_INT >= 29 ||
        context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    @Suppress("DEPRECATION")
    private fun legacy() = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Seesea")

    fun existing(context: Context): android.net.Uri? {
        if (!available(context)) return null
        if (Build.VERSION.SDK_INT < 29) {
            val file = File(legacy(), BackupSlot.FILE_NAME)
            return if (file.isFile && file.canonicalFile == file.absoluteFile) android.net.Uri.fromFile(file) else null
        }
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        return context.contentResolver.query(collection, arrayOf(MediaColumns._ID),
            "${MediaColumns.RELATIVE_PATH}=? AND ${MediaColumns.DISPLAY_NAME}=? AND ${MediaColumns.IS_PENDING}=0",
            arrayOf("$PATH/", BackupSlot.FILE_NAME), null)?.use { cursor ->
            check(cursor.count <= 1)
            if (cursor.moveToFirst()) ContentUris.withAppendedId(collection, cursor.getLong(0)) else null
        }
    }

    fun write(context: Context, source: File, publishedUri: (android.net.Uri) -> Unit = {}): Boolean {
        if (Build.VERSION.SDK_INT < 29) return writeLegacy(context, source, publishedUri)
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaColumns.DISPLAY_NAME, BackupSlot.FILE_NAME)
            put(MediaColumns.MIME_TYPE, "application/zip")
            put(MediaColumns.RELATIVE_PATH, "$PATH/")
            put(MediaColumns.IS_PENDING, 1)
        }) ?: return false
        var published = false
        try {
            val size = resolver.openOutputStream(uri)?.use { out -> source.inputStream().use { it.copyTo(out) } }
            check(size != null && size == source.length() && size > 0)
            published = resolver.update(uri, ContentValues().apply { put(MediaColumns.IS_PENDING, 0) }, null, null) == 1
            if (published) {
                published = false
                publishedUri(uri)
                published = true
            }
            return published
        } finally {
            if (!published) runCatching { check(resolver.delete(uri, null, null) == 1) }
        }
    }

    private fun writeLegacy(context: Context, source: File, publishedUri: (android.net.Uri) -> Unit): Boolean {
        val folder = legacy()
        check(folder.isDirectory || folder.mkdirs())
        val staged = File.createTempFile(".seesea-", ".tmp", folder)
        try {
            source.copyTo(staged, overwrite = true)
            val file = File(folder, BackupSlot.FILE_NAME)
            check(!file.exists() && staged.renameTo(file))
            android.media.MediaScannerConnection.scanFile(context, arrayOf(file.path), null, null)
            try {
                publishedUri(android.net.Uri.fromFile(file))
            } catch (e: Exception) {
                file.delete()
                throw e
            }
            return true
        } finally {
            staged.delete()
        }
    }

    fun prune(context: Context, days: Int, limit: Int, maxBytes: Long) {
        val files = mutableListOf<BackupChain.Stored>()
        if (Build.VERSION.SDK_INT >= 29) {
            val resolver = context.contentResolver
            val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            resolver.query(collection, arrayOf(MediaColumns._ID, MediaColumns.DISPLAY_NAME,
                MediaColumns.DATE_MODIFIED, MediaColumns.SIZE),
                "${MediaColumns.RELATIVE_PATH}=? AND ${MediaColumns.OWNER_PACKAGE_NAME}=? AND ${MediaColumns.IS_PENDING}=0",
                arrayOf("$PATH/", context.packageName), null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    if (!automatic.matches(cursor.getString(1).orEmpty())) continue
                    val uri = ContentUris.withAppendedId(collection, cursor.getLong(0))
                    files += BackupChain.Stored(cursor.getString(1), cursor.getLong(2) * 1000L, cursor.getLong(3)) { check(resolver.delete(uri, null, null) == 1) }
                }
            }
        } else if (available(context)) {
            legacy().listFiles()?.filter { it.isFile && automatic.matches(it.name) }?.forEach { file ->
                files += BackupChain.Stored(file.name, file.lastModified(), file.length()) { check(file.delete()) }
            }
        }
        val cutoff = System.currentTimeMillis() - days * 86_400_000L
        BackupChain.prune(files, cutoff, limit, maxBytes)
    }
}
