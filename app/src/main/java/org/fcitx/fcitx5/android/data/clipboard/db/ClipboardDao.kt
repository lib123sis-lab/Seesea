/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.clipboard.db

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

data class HistorySize(val id: Int, val timestamp: Long, val bytes: Long)

@Dao
interface ClipboardDao {
    @Insert
    suspend fun insert(clipboardEntry: ClipboardEntry): Long

    @Query("UPDATE ${ClipboardEntry.TABLE_NAME} SET pinned=:pinned, pinRank=0 WHERE id=:id")
    suspend fun updatePinStatus(id: Int, pinned: Boolean)

    @Query("SELECT id FROM ${ClipboardEntry.TABLE_NAME} WHERE pinned=1 AND deleted=0 ORDER BY pinRank, timestamp DESC, id DESC")
    suspend fun orderedPinnedIds(): List<Int>

    @Query("UPDATE ${ClipboardEntry.TABLE_NAME} SET pinRank=:rank WHERE id=:id AND pinned=1 AND deleted=0 AND pinRank<>:rank")
    suspend fun setPinRank(id: Int, rank: Int)

    @Query("UPDATE ${ClipboardEntry.TABLE_NAME} SET text=:text WHERE id=:id")
    suspend fun updateText(id: Int, text: String)

    @Query("UPDATE ${ClipboardEntry.TABLE_NAME} SET timestamp=:timestamp WHERE id=:id")
    suspend fun updateTime(id: Int, timestamp: Long)

    @Query("SELECT COUNT(*) FROM ${ClipboardEntry.TABLE_NAME} WHERE deleted=0")
    suspend fun itemCount(): Int

    /** Includes soft-deleted rows for guarded, transactional history replay. */
    @Query("SELECT * FROM ${ClipboardEntry.TABLE_NAME} WHERE id IN (:ids)")
    suspend fun getIncludingDeleted(ids: List<Int>): List<ClipboardEntry>
    @Query("SELECT * FROM ${ClipboardEntry.TABLE_NAME} WHERE id=:id AND deleted=0 LIMIT 1")
    suspend fun get(id: Int): ClipboardEntry?

    @Query("SELECT * FROM ${ClipboardEntry.TABLE_NAME} WHERE rowId=:rowId AND deleted=0 LIMIT 1")
    suspend fun get(rowId: Long): ClipboardEntry?

    @Query("SELECT EXISTS(SELECT 1 FROM ${ClipboardEntry.TABLE_NAME} WHERE pinned=0 AND deleted=0)")
    suspend fun haveUnpinned(): Boolean

    @Query("SELECT id, timestamp, LENGTH(CAST(text AS BLOB)) AS bytes FROM clipboard " +
        "WHERE pinned=0 AND deleted=0 ORDER BY timestamp DESC, id DESC")
    suspend fun historySizes(): List<HistorySize>

    @Query("SELECT * FROM ${ClipboardEntry.TABLE_NAME} WHERE pinned=1 AND deleted=0 ORDER BY pinRank, timestamp DESC, id DESC LIMIT 10001")
    suspend fun getPinnedForBackup(): List<ClipboardEntry>

    @Query("SELECT COALESCE(SUM(LENGTH(CAST(text AS BLOB))),0) FROM ${ClipboardEntry.TABLE_NAME} WHERE pinned=1 AND deleted=0")
    suspend fun pinnedTextBytesForBackup(): Long

    @Query("SELECT * FROM ${ClipboardEntry.TABLE_NAME} WHERE text=:text AND type=:type AND sensitive=:sensitive AND deleted=0 ORDER BY pinned DESC, id DESC LIMIT 1")
    suspend fun findForPinnedRestore(text: String, type: String, sensitive: Boolean): ClipboardEntry?

    @Query("SELECT * FROM ${ClipboardEntry.TABLE_NAME} WHERE deleted=0 ORDER BY pinned DESC, pinRank, timestamp DESC, id DESC")
    fun allEntries(): PagingSource<Int, ClipboardEntry>

    /** F: the quick-strip panel only needs a handful of entries, never the whole history. */
    @Query(
        "SELECT * FROM ${ClipboardEntry.TABLE_NAME} WHERE deleted=0 " +
            "ORDER BY pinned DESC, pinRank, timestamp DESC, id DESC LIMIT :limit"
    )
    suspend fun recent(limit: Int): List<ClipboardEntry>

    @Query("SELECT * FROM ${ClipboardEntry.TABLE_NAME} WHERE deleted=0 AND pinned=:pinned " +
        "AND type LIKE 'text/%' AND LENGTH(TRIM(text))>0 ORDER BY pinRank, timestamp DESC, id DESC LIMIT :limit OFFSET :offset")
    suspend fun sharePage(pinned: Boolean, limit: Int, offset: Int): List<ClipboardEntry>

    @Query("SELECT * FROM ${ClipboardEntry.TABLE_NAME} WHERE pinned=1 AND deleted=0 ORDER BY pinRank, timestamp DESC, id DESC LIMIT :limit")
    suspend fun pinned(limit: Int): List<ClipboardEntry>

    /** Retained (non-deleted, unpinned) bytes; used by the byte budget in [ClipboardManager]. */
    @Query("SELECT COALESCE(SUM(LENGTH(CAST(text AS BLOB))),0) FROM ${ClipboardEntry.TABLE_NAME} WHERE pinned=0 AND deleted=0")
    suspend fun unpinnedTextBytes(): Long

    @Query("SELECT * FROM ${ClipboardEntry.TABLE_NAME} WHERE text=:text AND sensitive=:sensitive AND deleted=0 LIMIT 1")
    suspend fun find(text: String, sensitive: Boolean = false): ClipboardEntry?

    @Query("SELECT id FROM ${ClipboardEntry.TABLE_NAME} WHERE deleted=0")
    suspend fun findAllIds(): IntArray

    @Query("SELECT id FROM ${ClipboardEntry.TABLE_NAME} WHERE pinned=0 AND deleted=0")
    suspend fun findUnpinnedIds(): IntArray

    @Query("UPDATE ${ClipboardEntry.TABLE_NAME} SET deleted=1 WHERE id in (:ids)")
    suspend fun markAsDeleted(vararg ids: Int)

    @Query("UPDATE ${ClipboardEntry.TABLE_NAME} SET DELETED=1 WHERE timestamp<:timestamp AND pinned=0 AND deleted=0")
    suspend fun markUnpinnedAsDeletedEarlierThan(timestamp: Long)

    @Query("UPDATE ${ClipboardEntry.TABLE_NAME} SET deleted=0 WHERE id in (:ids) AND deleted=1")
    suspend fun undoDelete(vararg ids: Int)

    @Query("DELETE FROM ${ClipboardEntry.TABLE_NAME} WHERE deleted=1")
    suspend fun realDelete()

    @Query("DELETE FROM ${ClipboardEntry.TABLE_NAME} WHERE pinned=0")
    suspend fun purgeUnpinned()
}
