// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

/** A database transaction merges pins without deleting history or publishing the system clipboard. */
object PinnedClipboardRestore {
    data class Existing(val id: Int, val pinned: Boolean)
    data class Result(val inserted: Int, val repinned: Int, val alreadyPinned: Int)
    interface Store {
        suspend fun <T> transaction(block: suspend () -> T): T
        suspend fun find(item: BackupPinnedClipboard.Item): Existing?
        suspend fun pin(id: Int)
        suspend fun insert(item: BackupPinnedClipboard.Item)
    }
    suspend fun restore(bytes: ByteArray, store: Store): Result {
        val items = BackupPinnedClipboard.decode(bytes)
        return store.transaction {
            var inserted = 0; var repinned = 0; var alreadyPinned = 0
            for (item in items) {
                val existing = store.find(item)
                when {
                    existing == null -> { store.insert(item); inserted++ }
                    !existing.pinned -> { store.pin(existing.id); repinned++ }
                    else -> alreadyPinned++
                }
            }
            Result(inserted, repinned, alreadyPinned)
        }
    }
}
