/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.clipboard

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardDatabase
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ClipboardHistoryStoreInstrumentedTest {
    @Test fun editedRecordRejectsWholeRedoAndKeepsOtherRowsVisible() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, ClipboardDatabase::class.java).build()
        try {
            val dao = db.clipboardDao()
            val first = dao.insert(ClipboardEntry(text = "synthetic one", timestamp = 10)).toInt()
            val second = dao.insert(ClipboardEntry(text = "synthetic two", timestamp = 20)).toInt()
            val store = ClipboardHistoryStore(db)
            val deleted = store.delete(listOf(first, second))
            assertEquals(2, deleted.size)
            assertTrue(store.restore(deleted))
            dao.updateText(first, "synthetic changed")
            assertFalse(store.redo(deleted))
            assertEquals("synthetic changed", dao.get(first)?.text)
            assertEquals("synthetic two", dao.get(second)?.text)
        } finally { db.close() }
    }

    @Test fun bulkDeletionPreservesPinnedRowsAndRestoresThemExactly() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, ClipboardDatabase::class.java).build()
        try {
            val dao = db.clipboardDao()
            val unpinned = dao.insert(ClipboardEntry(text = "synthetic", timestamp = 42)).toInt()
            val pinned = dao.insert(ClipboardEntry(text = "pinned", pinned = true, timestamp = 99)).toInt()
            val store = ClipboardHistoryStore(db)
            val deleted = store.deleteAll(skipPinned = true)
            assertEquals(listOf(unpinned), deleted.map { it.id })
            assertNotNull(dao.get(pinned))
            assertTrue(store.restore(deleted))
            assertEquals(42L, dao.get(unpinned)?.timestamp)
            assertTrue(store.redo(deleted))
            assertNull(dao.get(unpinned))
            assertTrue(dao.get(pinned)!!.pinned)
        } finally { db.close() }
    }
}
