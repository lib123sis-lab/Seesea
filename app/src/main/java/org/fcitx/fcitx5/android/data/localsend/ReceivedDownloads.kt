// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import java.io.File

/** Publish verified transfers only. A failed export never removes the original. */
internal object ReceivedDownloads {
    val folder = Environment.DIRECTORY_DOWNLOADS + "/Seesea"

    private const val ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    private fun settings(context: Context) =
        context.getSharedPreferences("nearby-directory", Context.MODE_PRIVATE)

    fun tree(context: Context): Uri? = settings(context).getString("tree", null)?.let(Uri::parse)

    fun label(context: Context): String = settings(context).getString("label", null) ?: folder

    private fun root(tree: Uri): Uri =
        DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    @Synchronized
    fun select(context: Context, selected: Uri?) {
        val resolver = context.contentResolver
        val previous = tree(context)
        val name = selected?.let {
            val columns = arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_FLAGS, DocumentsContract.Document.COLUMN_MIME_TYPE)
            val display = checkNotNull(resolver.query(root(it), columns, null, null, null)).use { cursor ->
                check(cursor.moveToFirst())
                check(cursor.getInt(1) and DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE != 0)
                check(cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR)
                cursor.getString(0)
            }
            resolver.takePersistableUriPermission(it, ACCESS)
            if (it.authority == "com.android.externalstorage.documents") {
                DocumentsContract.getTreeDocumentId(it).removePrefix("primary:").ifBlank { display }
            } else display
        }
        settings(context).edit().putString("tree", selected?.toString()).putString("label", name).apply()
        if (previous != null && previous != selected) runCatching {
            resolver.releasePersistableUriPermission(previous, ACCESS)
        }
    }

    fun folderIntent(context: Context): Intent {
        tree(context)?.let {
            return Intent(Intent.ACTION_VIEW).setDataAndType(root(it), DocumentsContract.Document.MIME_TYPE_DIR)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val uri = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:$folder")
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return if (intent.resolveActivity(context.packageManager) != null) intent else
            Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun open(context: Context) {
        try {
            context.startActivity(folderIntent(context))
        } catch (_: Exception) {
            context.startActivity(Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    @Synchronized
    fun publish(context: Context, source: File, keepOriginal: Boolean): Uri {
        require(source.isFile)
        val prefs = context.getSharedPreferences("received-exports", Context.MODE_PRIVATE)
        val selected = tree(context)
        val key = (selected?.toString() ?: "") + source.canonicalPath + ":" + source.length() + ":" + source.lastModified()
        if (keepOriginal) prefs.getString(key, null)?.let { saved ->
            val uri = Uri.parse(saved)
            if (runCatching { context.contentResolver.openFileDescriptor(uri, "r")?.use {
                    it.statSize == source.length()
                } }.getOrNull() == true) return uri
        }
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(source.extension.lowercase())
            ?: "application/octet-stream"
        val uri = if (selected != null) {
            val resolver = context.contentResolver
            val target = checkNotNull(DocumentsContract.createDocument(resolver, root(selected), mime, source.name))
            try {
                checkNotNull(resolver.openOutputStream(target, "w")).use { out ->
                    check(source.inputStream().use { it.copyTo(out, 131072) } == source.length())
                }
                checkNotNull(resolver.openFileDescriptor(target, "r")).use { fd ->
                    check(fd.statSize < 0 || fd.statSize == source.length())
                }
                target
            } catch (error: Throwable) {
                runCatching { DocumentsContract.deleteDocument(resolver, target) }
                throw error
            }
        } else if (Build.VERSION.SDK_INT >= 29) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, source.name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val row = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
            try {
                checkNotNull(resolver.openOutputStream(row, "w")).use { out ->
                    check(source.inputStream().use { it.copyTo(out, 131072) } == source.length())
                }
                check(resolver.openFileDescriptor(row, "r")?.use { it.statSize } == source.length())
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                check(resolver.update(row, values, null, null) == 1)
                row
            } catch (error: Throwable) {
                runCatching { resolver.delete(row, null, null) }
                throw error
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Seesea")
            check(dir.isDirectory || dir.mkdirs())
            var target = File(dir, source.name)
            var n = 1
            while (!target.createNewFile()) target = File(dir, "${n++}-${source.name}")
            try {
                target.outputStream().use { out ->
                    check(source.inputStream().use { it.copyTo(out) } == source.length())
                }
                android.media.MediaScannerConnection.scanFile(context, arrayOf(target.path), arrayOf(mime), null)
                androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".clipboard-sync.images", target)
            } catch (error: Throwable) {
                target.delete()
                throw error
            }
        }
        if (keepOriginal || !source.delete()) prefs.edit().putString(key, uri.toString()).apply()
        return uri
    }
}
