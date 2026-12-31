// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.File
import java.util.zip.ZipFile
import kotlinx.serialization.json.Json

/** Both export paths share a single full document. Never use a picker name as proof of ownership. */
internal object BackupPublication {
    private fun records(app: Context) = app.getSharedPreferences("auto-export-checks", Context.MODE_PRIVATE)
    private fun key(tree: Uri?) = "complete:" + (tree?.toString() ?: AutoExportDownloads.PATH)

    private fun displayName(app: Context, uri: Uri): String? {
        if (uri.scheme == "file") return uri.lastPathSegment
        return app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }

    private fun complete(file: File, app: Context): Boolean = runCatching {
        ZipFile(file).use { zip ->
            check(zip.getEntry(BackupChain.MARKER) == null)
            val entry = requireNotNull(zip.getEntry("manifest.json"))
            check(entry.size in 1..2097152)
            val bytes = ByteArray(entry.size.toInt())
            java.io.DataInputStream(zip.getInputStream(entry)).use {
                it.readFully(bytes)
                check(it.read() < 0)
            }
            BackupSchema.admit(bytes.toString(Charsets.UTF_8), app.packageName, Long.MAX_VALUE)
            true
        }
    }.getOrDefault(false)

    fun lastUri(app: Context, tree: Uri?): Uri? = records(app).getString(key(tree), null)?.let(Uri::parse)

    private fun selected(app: Context, tree: Uri?, manual: Boolean): Uri? {
        val previous = lastUri(app, tree)
        if (previous != null && runCatching { displayName(app, previous) }.getOrNull() == BackupSlot.FILE_NAME) {
            if (manual || inFolder(previous, tree)) return previous
        }
        return if (tree == null) AutoExportDownloads.existing(app) else AutoExportTree.existing(app, tree)
    }

    private fun inFolder(uri: Uri, tree: Uri?): Boolean = runCatching {
        if (uri.authority == "media") return@runCatching tree == null
        if (uri.scheme == "file") return@runCatching tree == null
        val parent = DocumentsContract.getDocumentId(uri).substringBeforeLast('/')
        if (tree == null) uri.authority == "com.android.externalstorage.documents" &&
            parent == "primary:${AutoExportDownloads.PATH}"
        else uri.authority == tree.authority && parent == DocumentsContract.getTreeDocumentId(tree)
    }.getOrDefault(false)

    private fun write(app: Context, uri: Uri, source: File) {
        requireNotNull(app.contentResolver.openOutputStream(uri, "wt")).use { out ->
            source.inputStream().use { it.copyTo(out) }
        }
    }

    /** Releases only the preceding automatic generation recorded at this very location. */
    private fun retireLegacy(app: Context, tree: Uri?) {
        val prefs = records(app)
        if (prefs.getString("location", null) != (tree?.toString() ?: "downloads")) return
        val chain = runCatching {
            Json.decodeFromString<List<BackupParent>>(prefs.getString("chain", null) ?: return)
                .also { list -> require(list.size <= BackupChain.LIMIT); list.forEach { it.validate() } }
        }.getOrNull() ?: return
        val editor = prefs.edit()
        for (parent in chain.asReversed()) {
            val uri = prefs.getString(parent.sha256, null)?.let(Uri::parse) ?: continue
            val removed = runCatching {
                if (displayName(app, uri) == null) return@runCatching true
                check(displayName(app, uri) == parent.name)
                check(AutoExportRunner.matchesArchive(app, uri, parent.length, parent.sha256))
                if (tree == null) app.contentResolver.delete(uri, null, null) == 1
                else DocumentsContract.deleteDocument(app.contentResolver, uri)
            }.getOrDefault(false)
            if (!removed) { editor.apply(); return }
            editor.remove(parent.sha256)
        }
        editor.remove("location").remove("chain").remove("manifest").remove("written").remove("id").apply()
    }

    /** Returns false only when a manual export needs to open the system picker. */
    @Synchronized
    fun publish(app: Context, source: File, automatic: Boolean, picked: Uri? = null): Boolean {
        val tree = AutoExportPrefs.customDirectory(app)
        val existing = if (picked == null) selected(app, tree, !automatic) else null
        if (existing == null && !automatic && picked == null) return false
        check(complete(source, app)) { "备份文件校验失败" }
        val resolver = app.contentResolver
        fun read(uri: Uri) = requireNotNull(resolver.openInputStream(uri))
        fun record(uri: Uri) {
            records(app).edit().putString(key(tree), uri.toString()).apply()
            if (inFolder(uri, tree)) retireLegacy(app, tree)
        }
        fun verifyNew(uri: Uri) {
            check(displayName(app, uri) == BackupSlot.FILE_NAME) { "已有同名文件，请检查保存位置" }
            BackupSlot.verify(source) { read(uri) }
            record(uri)
        }
        fun replace(uri: Uri) {
            BackupSlot.replace(app.cacheDir, source, { read(uri) }, { complete(it, app) }) {
                write(app, uri, it)
            }
            record(uri)
        }
        if (existing != null) {
            replace(existing)
        } else if (picked != null) {
            // A provider may have allocated a numbered placeholder while the
            // picker was open. Do not publish to it or remove an existing file.
            val name = displayName(app, picked)
            if (BackupSlot.numberedCopy(name)) {
                runCatching {
                    if (DocumentsContract.isDocumentUri(app, picked) && read(picked).use { it.read() == -1 }) {
                        DocumentsContract.deleteDocument(resolver, picked)
                    }
                }
                if (inFolder(picked, tree)) {
                    selected(app, tree, manual = false)?.let { replace(it); return true }
                }
                error("已有同名文件，请在保存位置选择原备份目录")
            }
            check(name == BackupSlot.FILE_NAME) { "请保留文件名 Seesea-user-data.zip" }
            runCatching {
                resolver.takePersistableUriPermission(picked,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
            if (read(picked).use { it.read() == -1 }) {
                write(app, picked, source)
                verifyNew(picked)
            } else {
                replace(picked)
            }
        } else {
            val ok = if (tree != null) AutoExportTree.write(app, tree, source, ::verifyNew)
                else AutoExportDownloads.write(app, source, ::verifyNew)
            check(ok) { "无法写入自动备份目录" }
        }
        return true
    }
}
