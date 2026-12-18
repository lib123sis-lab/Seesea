// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.clipboard.db

import androidx.room.*

@Entity(tableName = "pinned_images")
data class PinnedImageEntry(@PrimaryKey val name: String, val mime: String, val bytes: Long, val timestamp: Long)

@Dao
interface PinnedImageDao {
    @Query("SELECT * FROM pinned_images ORDER BY timestamp DESC, name LIMIT 101")
    suspend fun all(): List<PinnedImageEntry>
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entry: PinnedImageEntry)
    @Query("DELETE FROM pinned_images WHERE name = :name")
    suspend fun delete(name: String)
}

/** Separate new index. The existing text clipboard database and its migrations are unchanged. */
@Database(entities = [PinnedImageEntry::class], version = 1)
abstract class PinnedImageDatabase : RoomDatabase() {
    abstract fun images(): PinnedImageDao
}
