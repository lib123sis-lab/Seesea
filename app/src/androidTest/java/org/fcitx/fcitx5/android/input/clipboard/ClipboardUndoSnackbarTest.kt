/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.clipboard

import android.content.Intent
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.clipboard.ClipboardHistoryStore
import org.fcitx.fcitx5.android.data.clipboard.ClipboardRowFingerprint
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardDatabase
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.fcitx.fcitx5.android.data.theme.PenguinTheme
import org.fcitx.fcitx5.android.ui.main.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardUndoSnackbarTest {
    @Test fun replacementAndTimeoutKeepUndoPairedWithTheLatestIsolatedBatch() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        val db = Room.inMemoryDatabaseBuilder(context, ClipboardDatabase::class.java).build()
        val callbacks = CoroutineScope(Dispatchers.Main)
        try {
            val dao = db.clipboardDao()
            val first = dao.insert(ClipboardEntry(text = "fixture first", timestamp = 1)).toInt()
            val second = dao.insert(ClipboardEntry(text = "fixture second", timestamp = 2)).toInt()
            val third = dao.insert(ClipboardEntry(text = "fixture third", timestamp = 3)).toInt()
            val pinned = dao.insert(ClipboardEntry(text = "fixture pin", pinned = true, timestamp = 4)).toInt()
            val store = ClipboardHistoryStore(db)
            val journal = ClipboardDeleteJournal(object : ClipboardDeleteJournal.Store<ClipboardRowFingerprint> {
                override suspend fun delete(ids: List<Int>) = store.delete(ids)
                override suspend fun deleteAll(skipPinned: Boolean) = store.deleteAll(skipPinned)
                override suspend fun restore(items: List<ClipboardRowFingerprint>) = store.restore(items)
                override suspend fun redo(items: List<ClipboardRowFingerprint>) = store.redo(items)
            })
            lateinit var ui: ClipboardUi
            instrumentation.runOnMainSync {
                ui = ClipboardUi(activity, PenguinTheme.Light)
                activity.setContentView(ui.root)
            }
            instrumentation.waitForIdleSync()
            val tapped = CompletableDeferred<ClipboardDeleteJournal.Result>()
            var staleClicks = 0
            var firstShownAt = 0L
            assertEquals(ClipboardDeleteJournal.Result.APPLIED, journal.delete(listOf(first)))
            instrumentation.runOnMainSync {
                ui.showDeleteUndoSnackbar(journal.latestDeletionSize) { staleClicks++ }
                assertEquals(activity.getString(R.string.num_items_deleted, 1) + " · " +
                    activity.getString(R.string.undo), ui.undoSnackbar.text.toString())
                firstShownAt = SystemClock.uptimeMillis()
            }
            SystemClock.sleep(1_400)
            assertEquals(ClipboardDeleteJournal.Result.APPLIED, journal.deleteAll(skipPinned = true))
            instrumentation.runOnMainSync {
                ui.showDeleteUndoSnackbar(journal.latestDeletionSize) {
                    callbacks.launch { tapped.complete(journal.undo()) }
                }
                assertEquals(activity.getString(R.string.num_items_deleted, 2) + " · " +
                    activity.getString(R.string.undo), ui.undoSnackbar.text.toString())
            }
            assertNull(dao.get(first))
            assertNull(dao.get(second))
            assertNull(dao.get(third))
            assertNotNull(dao.get(pinned))

            SystemClock.sleep((firstShownAt + 3_250 - SystemClock.uptimeMillis()).coerceAtLeast(0))
            instrumentation.runOnMainSync {
                assertTrue(ui.undoSnackbar.isShown)
                assertFalse(ui.undoSnackbar.isFocusable)
                val at = SystemClock.uptimeMillis()
                val x = ui.undoSnackbar.x + ui.undoSnackbar.width / 2f
                val y = ui.undoSnackbar.y + ui.undoSnackbar.height / 2f
                for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                    val touch = MotionEvent.obtain(at, at, action, x, y, 0)
                    try { ui.root.dispatchTouchEvent(touch) } finally { touch.recycle() }
                }
            }
            assertEquals(ClipboardDeleteJournal.Result.APPLIED, withTimeout(2_000) { tapped.await() })
            assertEquals(0, staleClicks)
            assertNull(dao.get(first))
            assertNotNull(dao.get(second))
            assertNotNull(dao.get(third))
            assertNotNull(dao.get(pinned))

            assertEquals(ClipboardDeleteJournal.Result.APPLIED, journal.redo())
            instrumentation.runOnMainSync {
                ui.showDeleteUndoSnackbar(journal.latestDeletionSize) { staleClicks++ }
                assertTrue(ui.undoSnackbar.isShown)
            }
            SystemClock.sleep(3_250)
            instrumentation.runOnMainSync {
                assertEquals(View.GONE, ui.undoSnackbar.visibility)
                assertEquals(0, staleClicks)
            }
            assertTrue(journal.canUndo)
            assertEquals(ClipboardDeleteJournal.Result.APPLIED, journal.undo())
            assertNotNull(dao.get(second))
            assertNotNull(dao.get(third))
        } finally {
            callbacks.cancel()
            db.close()
            instrumentation.runOnMainSync { activity.finish() }
        }
    }
}
