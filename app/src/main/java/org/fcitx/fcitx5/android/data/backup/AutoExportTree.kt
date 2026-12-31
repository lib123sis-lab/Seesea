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

    /** The caller must verify ownership of this candidate before replacing its contents. */
    internal fun existing(context: Context, treeUri: Uri): Uri? = runCatching {
        val treeId = DocumentsContract.getTreeDocumentId(treeUri)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeId)
        val id = archiveId(context.contentResolver, children) ?: return@runCatching null
        DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
    }.getOrNull()

    /** Create a new archive only. Replacing a known backup belongs to the caller. */
    fun write(
        context: Context,
        treeUri: Uri,
        source: File,
        publishedUri: (Uri) -> Unit = {}
    ): Boolean = runCatching {
        val length = source.length()
        if (!source.isFile || length <= 0 || !hasWriteGrant(context, treeUri)) return@runCatching false
        val resolver = context.contentResolver
        val treeId = DocumentsContract.getTreeDocumentId(treeUri)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeId)
        if (archiveId(resolver, children) != null) return@runCatching false

        val parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeId)
        val created = DocumentsContract.createDocument(resolver, parent, MIME_ZIP, BackupSlot.FILE_NAME)
            ?: return@runCatching false
        var published = false
        try {
            // Reject provider-added suffixes and conflicting documents before writing any data.
            check(archiveId(resolver, children) == DocumentsContract.getDocumentId(created))
            val copied = resolver.openOutputStream(created)?.use { output ->
                source.inputStream().use { input -> input.copyTo(output) }
            }
            check(copied == length)
            publishedUri(created) // The runner reads back and verifies the length and SHA-256.
            published = true
        } finally {
            if (!published) runCatching { DocumentsContract.deleteDocument(resolver, created) }
        }
        true
    }.getOrDefault(false)

    /** A failed, partial or ambiguous listing cannot establish that the name is available. */
    private fun archiveId(resolver: ContentResolver, children: Uri): String? {
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        return requireNotNull(resolver.query(children, projection, null, null, null)).use { cursor ->
            check(!cursor.extras.getBoolean(DocumentsContract.EXTRA_LOADING))
            check(cursor.extras.getString(DocumentsContract.EXTRA_ERROR) == null)
            val id = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val name = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mime = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            var match: String? = null
            while (cursor.moveToNext()) {
                if (requireNotNull(cursor.getString(name)) != BackupSlot.FILE_NAME) continue
                check(requireNotNull(cursor.getString(mime)) != DocumentsContract.Document.MIME_TYPE_DIR)
                check(match == null)
                match = requireNotNull(cursor.getString(id))
            }
            match
        }
    }
}
