// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import android.os.SystemClock
import android.view.MotionEvent
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test

class InkPadFeedbackInstrumentedTest {
    @Test fun hidingAndRestoringBottomControlsPreservesPageCoordinatesAndLowStrokes() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            var changes = 0
            val pad = InkPad(instrumentation.targetContext, strokeFeedback = {}) { changes++ }
            fun layout(inset: Int) {
                pad.bottomInsetPx = inset
                pad.layout(0, 0, 400, 300 - inset)
                assertEquals(300, pad.pageHeightPx)
                assertEquals(0, pad.top)
            }
            fun stroke(y: Float) {
                val now = SystemClock.uptimeMillis()
                for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                    val event = MotionEvent.obtain(now, now, action, 60f + action * 10f, y, 0)
                    pad.onTouchEvent(event)
                    event.recycle()
                }
            }
            layout(54)
            stroke(100f)
            val first = pad.snapshot().single().first().toList()
            layout(0)
            assertEquals(first, pad.snapshot().single().first().toList())
            stroke(285f)
            val raw = pad.snapshot().map { stroke -> stroke.map { it.toList() } }
            val times = pad.snapshotTimes().map { it.toList() }
            assertEquals(2, raw.size)
            assertEquals(285f, raw.last().first()[1] * pad.resources.displayMetrics.density, .01f)
            val before = changes
            repeat(3) {
                layout(54)
                assertEquals(raw, pad.snapshot().map { stroke -> stroke.map { it.toList() } })
                layout(0)
                assertEquals(raw, pad.snapshot().map { stroke -> stroke.map { it.toList() } })
                assertEquals(times, pad.snapshotTimes().map { it.toList() })
            }
            assertEquals(before, changes)
            pad.undo()
            assertEquals(first, pad.snapshot().single().first().toList())
        }
    }

    @Test fun keyboardInkAcknowledgesDownAndSkipsReplayedPress() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val key = android.view.View(instrumentation.targetContext)
            var pulses = 0
            var taps = 0
            val pad = InkPad(instrumentation.targetContext, strokeFeedback = { pulses++ }) {}
            pad.layout(0, 0, 300, 300)
            pad.tapTargetAt = { _, _ -> key }
            pad.onKeyTap = { taps++ }
            val start = SystemClock.uptimeMillis()
            fun send(action: Int, offset: Long, x: Float) {
                val event = MotionEvent.obtain(start, start + offset, action, x, 55f, 0)
                try { pad.onTouchEvent(event) } finally { event.recycle() }
            }
            pad.acknowledgedDown = start
            send(MotionEvent.ACTION_DOWN, 0, 50f)
            send(MotionEvent.ACTION_MOVE, 5, 250f)
            send(MotionEvent.ACTION_UP, 10, 250f)
            assertEquals(0, pulses)
            assertEquals(0, taps)
            send(MotionEvent.ACTION_DOWN, 20, 50f)
            assertEquals(1, pulses)
            assertEquals(0, taps)
            send(MotionEvent.ACTION_UP, 30, 50f)
            assertEquals(1, pulses)
            assertEquals(1, taps)
        }
    }

    @Test fun feedbackRunsOncePerAcceptedStrokeNeverPerMoveOrUndo() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            var feedback = 0
            val pad = InkPad(instrumentation.targetContext, strokeFeedback = { feedback++ }) {}
            pad.layout(0, 0, 300, 300)
            fun touch(action: Int) {
                val now = SystemClock.uptimeMillis()
                val event = MotionEvent.obtain(now, now, action, 50f, 60f, 0)
                pad.onTouchEvent(event)
                event.recycle()
            }
            touch(MotionEvent.ACTION_DOWN)
            repeat(30) { touch(MotionEvent.ACTION_MOVE) }
            touch(MotionEvent.ACTION_UP)
            assertEquals(1, feedback)
            pad.undo()
            pad.clear()
            assertEquals(1, feedback)
            touch(MotionEvent.ACTION_DOWN)
            touch(MotionEvent.ACTION_CANCEL)
            assertEquals(2, feedback)
        }
    }
}
