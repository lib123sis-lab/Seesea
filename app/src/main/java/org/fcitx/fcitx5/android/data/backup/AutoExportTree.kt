// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File

/**
 * Writes completed automatic exports into a user-selected Storage Access Framework tree.
 * Platform [DocumentsContract] APIs are used directly so the app does not need an extra
 * `androidx.documentfile` dependency.
 */
internal object AutoExportTree {

    private const val MIME_ZIP = "application/zip"
    private const val DAY_MS = 24L * 60L * 60L * 1000L

    private data class Entry(val uri: Uri, val name: String, val modified: Long, val size: Long)

    /** True when the tree URI still carries the persisted write grant saved by the picker. */
    fun hasWriteGrant(context: Context, treeUri: Uri): Boolean =
        context.contentResolver.persistedUriPermissions.any {
            it.uri == treeUri && it.isWritePermission
        }

    /** Human readable folder name for the settings summary, without throwing on odd providers. */
    fun displayName(context: Context, treeUri: Uri): String {
        val treeId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
        if (treeId != null) {
            val rootUri = runCatching {
                DocumentsContract.buildDocumentUriUsingTree(treeUri, treeId)
            }.getOrNull()
            if (rootUri != null) {
                runCatching {
                    context.contentResolver.query(
                        rootUri,
                        arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                        null, null, null
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) return cursor.getString(0)
                    }
                }
            }
        }
        return treeUri.lastPathSegment ?: treeUri.toString()
    }

    /**
     * Compact path for the settings summary: the provider path behind the tree URI, middle
     * ellipsized when long so the folder name stays visible on narrow screens.
     */
    fun pathSummary(context: Context, treeUri: Uri, maxLength: Int = 42): String {
        val treeId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
        val raw = treeId
            ?.substringAfter(':', treeId)
            ?.takeIf { it.isNotBlank() }
            ?: displayName(context, treeUri)
        val normalized = raw.replace(':', '/').trim('/').ifBlank { raw }
        return middleEllipsize(normalized, maxLength)
    }

    private fun middleEllipsize(value: String, maxLength: Int): String {
        if (maxLength <= 3 || value.length <= maxLength) return value
        val keep = maxLength - 1
        val head = keep / 2
        val tail = keep - head
        return value.take(head) + "\u2026" + value.takeLast(tail)
    }

    /**
     * Copies [source] into the selected tree, replacing an older file with the same name and
     * pruning the copied archives with the same retention rules as the app-private directory.
     * Returns false when the tree cannot be written (for example after a revoked grant).
     */
    fun write(
        context: Context,
        treeUri: Uri,
        source: File,
        retentionDays: Int,
        maxBackups: Int,
        maxTotalBytes: Long
    ): Boolean {
        val resolver = context.contentResolver
        val treeId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: return false
        val parent = runCatching {
            DocumentsContract.buildDocumentUriUsingTree(treeUri, treeId)
        }.getOrNull() ?: return false
        if (!hasWriteGrant(context, treeUri)) return false

        // A retried job must not accumulate duplicate names in the folder.
        entries(resolver, treeUri, treeId)
            .firstOrNull { it.name == source.name }
            ?.let { runCatching { DocumentsContract.deleteDocument(resolver, it.uri) } }

        val created = runCatching {
            DocumentsContract.createDocument(resolver, parent, MIME_ZIP, source.name)
        }.getOrNull() ?: return false

        val copied = runCatching {
            resolver.openOutputStream(created)?.use { output ->
                source.inputStream().use { input -> input.copyTo(output) }
            } != null
        }.getOrDefault(false)
        if (!copied) {
            runCatching { DocumentsContract.deleteDocument(resolver, created) }
            return false
        }

        runCatching { prune(resolver, treeUri, treeId, retentionDays, maxBackups, maxTotalBytes) }
        return true
    }

    private fun entries(resolver: ContentResolver, treeUri: Uri, treeId: String): List<Entry> {
        val children = runCatching {
            DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeId)
        }.getOrNull() ?: return emptyList()
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE
        )
        val result = mutableListOf<Entry>()
        runCatching {
            resolver.query(children, projection, null, null, null)?.use { cursor ->
                val idColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val modifiedColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                val sizeColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                while (cursor.moveToNext()) {
                    if (idColumn < 0 || nameColumn < 0) continue
                    val mime = if (mimeColumn >= 0) cursor.getString(mimeColumn) else null
                    val name = cursor.getString(nameColumn) ?: continue
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) continue
                    if (mime != MIME_ZIP && !name.endsWith(".zip", ignoreCase = true)) continue
                    val documentId = cursor.getString(idColumn) ?: continue
                    val uri = runCatching {
                        DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
                    }.getOrNull() ?: continue
                    result += Entry(
                        uri = uri,
                        name = name,
                        modified = if (modifiedColumn >= 0) cursor.getLong(modifiedColumn) else 0L,
                        size = if (sizeColumn >= 0) cursor.getLong(sizeColumn) else 0L
                    )
                }
            }
        }
        return result
    }

    private fun prune(
        resolver: ContentResolver,
        treeUri: Uri,
        treeId: String,
        retentionDays: Int,
        maxBackups: Int,
        maxTotalBytes: Long
    ) {
        val cutoff = System.currentTimeMillis() - retentionDays.coerceAtLeast(1) * DAY_MS
        var total = 0L
        entries(resolver, treeUri, treeId)
            .sortedByDescending { it.modified }
            .forEachIndexed { index, entry ->
                total += entry.size
                val tooOld = entry.modified > 0 && entry.modified < cutoff
                if (tooOld || index >= maxBackups || (index > 0 && total > maxTotalBytes)) {
                    runCatching { DocumentsContract.deleteDocument(resolver, entry.uri) }
                }
            }
    }
}
