/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.clipboard

import android.content.Intent
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.fcitx.fcitx5.android.data.clipboard.ClipboardHistoryStore
import org.fcitx.fcitx5.android.data.clipboard.ClipboardRowFingerprint
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardDatabase
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.fcitx.fcitx5.android.data.theme.PenguinTheme
import org.fcitx.fcitx5.android.ui.main.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class ClipboardNarrowToolbarTest {
    @Test fun narrowToolbarReachesPowerAndDeleteWithAnIsolatedHistory() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        val db = Room.inMemoryDatabaseBuilder(context, ClipboardDatabase::class.java).build()
        try {
            val dao = db.clipboardDao()
            val one = dao.insert(ClipboardEntry(text = "synthetic first")).toInt()
            val two = dao.insert(ClipboardEntry(text = "synthetic second")).toInt()
            val pin = dao.insert(ClipboardEntry(text = "synthetic pin", pinned = true)).toInt()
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
                val density = context.resources.displayMetrics.density
                // Close, send and delete total 136dp even without the optional mascot.
                val width = (120 * density).roundToInt()
                val height = (40 * density).roundToInt()
                activity.setContentView(FrameLayout(activity).apply {
                    addView(ui.extension, FrameLayout.LayoutParams(width, height))
                })
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                val width = ui.extension.width
                assertTrue(ui.extension.getChildAt(0).width > width)
            }
            fun touch(button: View) {
                var clicked = false
                instrumentation.runOnMainSync {
                    val row = ui.extension.getChildAt(0)
                    ui.extension.scrollTo(button.left, 0)
                    val x = row.left + button.left + button.width / 2f - ui.extension.scrollX
                    val y = row.top + button.top + button.height / 2f
                    assertTrue(x > 0f && x < ui.extension.width)
                    button.setOnClickListener { clicked = true }
                    val down = SystemClock.uptimeMillis()
                    for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
                        try { ui.extension.dispatchTouchEvent(event) }
                        finally { event.recycle() }
                    }
                }
                instrumentation.waitForIdleSync()
                assertTrue("Toolbar button did not receive the tap", clicked)
            }
            fun togglePosition(state: ClipboardStateMachine.State): Int {
                instrumentation.runOnMainSync { ui.switchUiByState(state) }
                instrumentation.waitForIdleSync()
                val location = IntArray(2)
                instrumentation.runOnMainSync { ui.powerButton.getLocationOnScreen(location) }
                return location[0]
            }
            fun switchTrack(): android.graphics.Rect {
                lateinit var result: android.graphics.Rect
                instrumentation.runOnMainSync {
                    val toggle = ui.powerButton
                    toggle.jumpDrawablesToCurrentState()
                    val bitmap = android.graphics.Bitmap.createBitmap(toggle.width, toggle.height,
                        android.graphics.Bitmap.Config.ARGB_8888)
                    try {
                        toggle.draw(android.graphics.Canvas(bitmap))
                        result = android.graphics.Rect(toggle.trackDrawable.bounds)
                        val thumb = toggle.thumbDrawable.bounds
                        assertTrue("Thumb $thumb must stay inside $result", result.contains(thumb))
                        assertEquals(thumb.height(), thumb.width())
                        assertTrue(result.left >= 0 && result.right <= toggle.width)
                    } finally { bitmap.recycle() }
                }
                return result
            }
            val start = togglePosition(ClipboardStateMachine.State.Normal)
            assertEquals(start, togglePosition(ClipboardStateMachine.State.EnableListening))
            assertEquals(start, togglePosition(ClipboardStateMachine.State.Normal))
            instrumentation.runOnMainSync {
                ui.powerButton.setOnCheckedChangeListener { _, enabled ->
                    ui.switchUiByState(if (enabled) ClipboardStateMachine.State.Normal
                        else ClipboardStateMachine.State.EnableListening)
                }
                ui.showCandidates(listOf("sample" to "synthetic entry"))
                assertEquals(View.VISIBLE, ui.candidateStrip.visibility)
            }
            val track = switchTrack()
            repeat(2) {
                touch(ui.powerButton)
                assertEquals(track, switchTrack())
                instrumentation.runOnMainSync {
                    assertEquals(2, ui.viewAnimator.displayedChild)
                    ui.showCandidates(listOf("stale" to "stale"))
                    assertEquals(View.GONE, ui.candidateStrip.visibility)
                    assertEquals(View.INVISIBLE, ui.sendCurrentButton.visibility)
                    assertEquals(View.INVISIBLE, ui.deleteAllButton.visibility)
                }
                val offX = IntArray(2)
                instrumentation.runOnMainSync { ui.powerButton.getLocationOnScreen(offX) }
                touch(ui.powerButton)
                assertEquals(track, switchTrack())
                instrumentation.runOnMainSync {
                    val onX = IntArray(2)
                    ui.powerButton.getLocationOnScreen(onX)
                    assertEquals(offX[0], onX[0])
                    assertEquals(0, ui.viewAnimator.displayedChild)
                    assertEquals(View.GONE, ui.candidateStrip.visibility)
                }
            }
            touch(ui.sendCurrentButton)
            touch(ui.deleteAllButton)
            assertEquals(ClipboardDeleteJournal.Result.APPLIED, journal.deleteAll(skipPinned = true))
            assertNull(dao.get(one))
            assertNull(dao.get(two))
            assertNotNull(dao.get(pin))
            // History restoration is a data operation, not a toolbar action.
            assertEquals(ClipboardDeleteJournal.Result.APPLIED, journal.undo())
            assertNotNull(dao.get(one))
            assertNotNull(dao.get(two))
            assertEquals(ClipboardDeleteJournal.Result.APPLIED, journal.redo())
            assertNull(dao.get(one))
            assertNull(dao.get(two))
            assertNotNull(dao.get(pin))
        } finally {
            db.close()
            instrumentation.runOnMainSync { activity.finish() }
        }
    }
}
