/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.clipboard

import androidx.room.withTransaction
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardDatabase
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import java.security.MessageDigest

/** History retains no clipboard text. Each digest and metadata snapshot identifies the row state. */
internal data class ClipboardRowFingerprint(
    val id: Int,
    val textSha256: String,
    val pinned: Boolean,
    val timestamp: Long,
    val type: String,
    val sensitive: Boolean,
) {
    companion object {
        fun from(row: ClipboardEntry): ClipboardRowFingerprint {
            val bytes = MessageDigest.getInstance("SHA-256").digest(row.text.toByteArray(Charsets.UTF_8))
            val digits = "0123456789abcdef"
            val digest = buildString(bytes.size * 2) {
                for (byte in bytes) {
                    val value = byte.toInt() and 0xff
                    append(digits[value ushr 4])
                    append(digits[value and 15])
                }
            }
            return ClipboardRowFingerprint(row.id, digest, row.pinned, row.timestamp, row.type, row.sensitive)
        }
    }
}

/** Atomic soft-delete batches, with full row fingerprint comparison before history replay. */
internal class ClipboardHistoryStore(
    private val db: ClipboardDatabase,
    private val onChanged: suspend () -> Unit = {},
) {
    private val dao get() = db.clipboardDao()

    private suspend fun fetch(ids: List<Int>): List<ClipboardEntry> =
        ids.distinct().chunked(500).flatMap { dao.getIncludingDeleted(it) }

    suspend fun delete(ids: List<Int>): List<ClipboardRowFingerprint> {
        val rows = db.withTransaction {
            val present = fetch(ids).filterNot { it.deleted }
            present.map { it.id }.chunked(500).forEach { dao.markAsDeleted(*it.toIntArray()) }
            present.map(ClipboardRowFingerprint::from)
        }
        notifyAfterCommit(rows.isNotEmpty())
        return rows
    }

    suspend fun deleteAll(skipPinned: Boolean): List<ClipboardRowFingerprint> {
        val rows = db.withTransaction {
            val ids = if (skipPinned) dao.findUnpinnedIds() else dao.findAllIds()
            val present = fetch(ids.asList()).filterNot { it.deleted }
            present.map { it.id }.chunked(500).forEach { dao.markAsDeleted(*it.toIntArray()) }
            present.map(ClipboardRowFingerprint::from)
        }
        notifyAfterCommit(rows.isNotEmpty())
        return rows
    }

    suspend fun restore(rows: List<ClipboardRowFingerprint>): Boolean = replay(rows, deleted = true)
    suspend fun redo(rows: List<ClipboardRowFingerprint>): Boolean = replay(rows, deleted = false)

    private suspend fun replay(rows: List<ClipboardRowFingerprint>, deleted: Boolean): Boolean {
        val applied = db.withTransaction {
            val current = fetch(rows.map { it.id }).associateBy { it.id }
            if (rows.map { it.id }.distinct().size != rows.size || rows.any { expected ->
                val row = current[expected.id]
                row == null || row.deleted != deleted || ClipboardRowFingerprint.from(row) != expected
            }) {
                false
            } else {
                rows.map { it.id }.chunked(500).forEach { chunk ->
                    if (deleted) dao.undoDelete(*chunk.toIntArray())
                    else dao.markAsDeleted(*chunk.toIntArray())
                }
                true
            }
        }
        notifyAfterCommit(applied && rows.isNotEmpty())
        return applied
    }

    // A refresh failure after commit must not be reported as a failed transaction.
    private suspend fun notifyAfterCommit(changed: Boolean) {
        if (changed) runCatching { onChanged() }
    }
}
