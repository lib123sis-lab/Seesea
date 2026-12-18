// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.clipboard

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardDatabase
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class ClipboardPurgeTest {
    @Test fun onlyPinsSurviveEvenAfterUndo() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, ClipboardDatabase::class.java).build()
        try {
            val dao = db.clipboardDao()
            dao.insert(ClipboardEntry(text = "pin", pinned = true))
            dao.insert(ClipboardEntry(text = "中文🍎"))
            assertEquals(10L, dao.historySizes().single().bytes)
            val removed = dao.insert(ClipboardEntry(text = "deleted", deleted = true))
            dao.purgeUnpinned()
            dao.undoDelete(removed.toInt())
            assertEquals(listOf("pin"), dao.recent(20).map { it.text })
        } finally {
            db.close()
        }
    }
}
