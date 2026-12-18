// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.clipboard

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardDatabase
import org.junit.Assert.assertEquals
import org.junit.Test

class ClipboardMigrationTest {
    @Test fun migrateVersionFourAndReopenInManualOrder() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "clipboard-migration-${java.util.UUID.randomUUID()}.db"
        fun open() = Room.databaseBuilder(context, ClipboardDatabase::class.java, name).build()
        try {
            context.openOrCreateDatabase(name, 0, null).use {
                it.execSQL("""CREATE TABLE clipboard (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    text TEXT NOT NULL, pinned INTEGER NOT NULL, timestamp INTEGER NOT NULL DEFAULT -1,
                    type TEXT NOT NULL DEFAULT 'text/plain', deleted INTEGER NOT NULL DEFAULT 0,
                    sensitive INTEGER NOT NULL DEFAULT 0)""")
                it.execSQL("""INSERT INTO clipboard (id,text,pinned,timestamp,deleted) VALUES
                    (1,'older',1,10,0),(2,'newer',1,20,0),(3,'recent',0,30,0),(4,'removed',1,40,1)""")
                it.version = 4
            }
            runBlocking {
                val db = open()
                try {
                    val dao = db.clipboardDao()
                    assertEquals(listOf(2, 1), dao.orderedPinnedIds())
                    dao.setPinRank(1, 1)
                    dao.setPinRank(2, 2)
                } finally { db.close() }
                val reopened = open()
                try {
                    val dao = reopened.clipboardDao()
                    assertEquals(listOf("older", "newer"), dao.getPinnedForBackup().map { row -> row.text })
                    assertEquals(true, dao.haveUnpinned())
                } finally { reopened.close() }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
