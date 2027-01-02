package org.fcitx.fcitx5.android.input.handwriting

import android.os.Build
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InkPadStylusInstrumentedTest {
    private fun event(action: Int, tools: IntArray, flags: Int = 0, time: Long = SystemClock.uptimeMillis()): MotionEvent {
        val properties = tools.mapIndexed { id, tool -> MotionEvent.PointerProperties().apply { this.id = id; toolType = tool } }.toTypedArray()
        val coordinates = tools.mapIndexed { index, _ -> MotionEvent.PointerCoords().apply { x = 60f + index * 80f; y = 50f + index * 50f; pressure = 1f; size = .1f } }.toTypedArray()
        return MotionEvent.obtain(time - 10, time, action, tools.size, properties, coordinates, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_STYLUS, flags)
    }
    @Test fun batchedMovesAndOtherPointerChangesRetainActivePenSamples() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val pad = InkPad(InstrumentationRegistry.getInstrumentation().targetContext) {}
            pad.layout(0, 0, 300, 300)
            val pen = intArrayOf(MotionEvent.TOOL_TYPE_STYLUS)
            val both = intArrayOf(MotionEvent.TOOL_TYPE_STYLUS, MotionEvent.TOOL_TYPE_FINGER)
            val now = SystemClock.uptimeMillis()
            val move = event(MotionEvent.ACTION_MOVE, pen, time = now + 1)
            move.addBatch(now + 2, 72f, 55f, 1f, .1f, 0)
            val events = listOf(
                event(MotionEvent.ACTION_DOWN, pen, time = now),
                move,
                event(MotionEvent.ACTION_POINTER_DOWN or (1 shl 8), both, time = now + 3)
                    .apply { offsetLocation(20f, 0f) },
                event(MotionEvent.ACTION_POINTER_UP or (1 shl 8), both, time = now + 4)
                    .apply { offsetLocation(35f, 0f) },
                event(MotionEvent.ACTION_UP, pen, time = now + 5),
            )
            try {
                events.forEach { pad.onTouchEvent(it) }
                assertArrayEquals(LongArray(6) { now + it }, pad.snapshotTimes().single())
                val density = pad.resources.displayMetrics.density
                val xs = pad.snapshot().single().map { it[0] * density }.toFloatArray()
                assertArrayEquals(floatArrayOf(60f, 60f, 72f, 80f, 95f, 60f), xs, .001f)
            } finally {
                events.forEach { it.recycle() }
            }
        }
    }

    @Test fun stylusTakesOverUnfinishedPalmAndSurvivesOtherPointer() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val pad = InkPad(InstrumentationRegistry.getInstrumentation().targetContext) {}
            pad.layout(0, 0, 300, 300)
            val finger = intArrayOf(MotionEvent.TOOL_TYPE_FINGER)
            val both = intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_STYLUS)
            for (e in listOf(event(MotionEvent.ACTION_DOWN, finger), event(MotionEvent.ACTION_POINTER_DOWN or (1 shl 8), both), event(MotionEvent.ACTION_MOVE, both), event(MotionEvent.ACTION_POINTER_UP or (1 shl 8), both))) {
                pad.onTouchEvent(e); e.recycle()
            }
            assertEquals(1, pad.snapshot().size)
            assertTrue(pad.hasInk())
            assertEquals(pad.snapshot()[0].size, pad.snapshotTimes()[0].size)
        }
    }
    @Test fun canceledPalmIsNotCommittedAndOrdinaryFingerStillWorks() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val pad = InkPad(InstrumentationRegistry.getInstrumentation().targetContext) {}
            pad.layout(0, 0, 300, 300)
            val finger = intArrayOf(MotionEvent.TOOL_TYPE_FINGER)
            var e = event(MotionEvent.ACTION_DOWN, finger); pad.onTouchEvent(e); e.recycle()
            e = event(MotionEvent.ACTION_CANCEL, finger); pad.onTouchEvent(e); e.recycle()
            assertTrue(pad.snapshot().isEmpty())
            e = event(MotionEvent.ACTION_DOWN, finger); pad.onTouchEvent(e); e.recycle()
            e = event(MotionEvent.ACTION_UP, finger); pad.onTouchEvent(e); e.recycle()
            assertEquals(1, pad.snapshot().size)
            if (Build.VERSION.SDK_INT >= 33) {
                pad.clear()
                e = event(MotionEvent.ACTION_DOWN, finger); pad.onTouchEvent(e); e.recycle()
                e = event(MotionEvent.ACTION_UP, finger, MotionEvent.FLAG_CANCELED); pad.onTouchEvent(e); e.recycle()
                assertTrue(pad.snapshot().isEmpty())
            }
        }
    }
}
