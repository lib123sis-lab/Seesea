// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import android.view.MotionEvent
import androidx.recyclerview.widget.RecyclerView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test

class CandidateSwipeInstrumentedTest {
    @Test fun dragAndMenuReleaseThePressedViewWithoutClicking() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val view = org.fcitx.fcitx5.android.input.keyboard.CustomGestureView(instrumentation.targetContext)
            view.layout(0, 0, 400, 400)
            var menus = 0
            var clicks = 0
            view.setOnClickListener { clicks++ }
            val press = CandidatePress(view, { 1L }, { true }) { menus++ }
            view.setOnTouchListener(press)
            fun send(action: Int, y: Float = 100f) {
                val e = MotionEvent.obtain(0L, 20L, action, 100f, y, 0)
                try { view.dispatchTouchEvent(e) } finally { e.recycle() }
            }
            send(MotionEvent.ACTION_DOWN)
            send(MotionEvent.ACTION_MOVE, 260f)
            press.run()
            send(MotionEvent.ACTION_UP)
            assertEquals(false, view.isPressed)
            assertEquals(0, menus)
            send(MotionEvent.ACTION_DOWN)
            press.activate()
            press.run()
            send(MotionEvent.ACTION_UP)
            assertEquals(false, view.isPressed)
            assertEquals(1, menus)
            assertEquals(0, clicks)
            send(MotionEvent.ACTION_DOWN)
            send(MotionEvent.ACTION_UP)
            assertEquals(1, clicks)
        }
    }

    @Test fun onePagePerSwipeAndNoneAfterCancelOrDisable() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val row = RecyclerView(instrumentation.targetContext)
            val pages = mutableListOf<Int>()
            var enabled = true
            val listener = CandidateStripSwipeListener(row, { enabled }) { pages.add(it) }
            fun event(action: Int, x: Float, time: Long, intercept: Boolean = false) {
                val e = MotionEvent.obtain(0L, time, action, x * row.resources.displayMetrics.density, 4f, 0)
                try {
                    if (intercept) listener.onInterceptTouchEvent(row, e)
                    else listener.onTouchEvent(row, e)
                } finally {
                    e.recycle()
                }
            }
            fun start() {
                event(MotionEvent.ACTION_DOWN, 100f, 0L, true)
                event(MotionEvent.ACTION_MOVE, 50f, 70L, true)
            }
            start()
            event(MotionEvent.ACTION_CANCEL, 20f, 100L)
            event(MotionEvent.ACTION_UP, 20f, 120L)
            start()
            enabled = false
            event(MotionEvent.ACTION_UP, 20f, 120L)
            assertEquals(emptyList<Int>(), pages)
            enabled = true
            start()
            event(MotionEvent.ACTION_UP, 20f, 120L)
            event(MotionEvent.ACTION_UP, 20f, 120L)
            assertEquals(listOf(1), pages)
        }
    }
}
