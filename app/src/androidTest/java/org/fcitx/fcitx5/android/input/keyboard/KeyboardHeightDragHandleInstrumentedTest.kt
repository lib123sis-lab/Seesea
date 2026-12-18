/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KeyboardHeightDragHandleInstrumentedTest {
    @Test fun cancelRollsBackLiveRatioWithoutCommitting() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
            // M-39: a move shorter than the 12dp deadzone must not start the drag.
            val start = maxOf(
                slop,
                KeyboardHeightDragHandle.DEADZONE_DP * context.resources.displayMetrics.density
            ) + 5f
            var live = 1f
            var cancels = 0
            val committed = mutableListOf<Float>()
            val handle = KeyboardHeightDragHandle(context, { 0 }, { 1000 }, { 1f },
                { live = it }, { committed.add(it) }, { live = 1f; cancels++ })
            val down = SystemClock.uptimeMillis()
            fun send(action: Int, y: Float, offset: Long) {
                val event = MotionEvent.obtain(down, down + offset, action, 10f, y, 0)
                try { handle.onTouchEvent(event) } finally { event.recycle() }
            }
            send(MotionEvent.ACTION_DOWN, 0f, 0)
            send(MotionEvent.ACTION_MOVE, start, 20)
            // The crossing move only re-anchors; the next one produces the live update.
            send(MotionEvent.ACTION_MOVE, start + 100f, 40)
            assertTrue(live < 1f)
            send(MotionEvent.ACTION_CANCEL, start + 100f, 60)
            assertTrue(committed.isEmpty())
            assertEquals(1, cancels)
            assertEquals(1f, live, 0.0001f)
        }
    }

    @Test fun accessibilityActionsStepAndCommitWithoutADrag() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            var ratio = 1f
            var cancels = 0
            val committed = mutableListOf<Float>()
            val handle = KeyboardHeightDragHandle(context, { 0 }, { 1000 }, { ratio },
                {}, { ratio = it; committed.add(it) }, { cancels++ })
            val grow = handle.createAccessibilityNodeInfo().actionList
                .first { it.label == context.getString(R.string.keyboard_height_drag_grow) }
            val shrink = handle.createAccessibilityNodeInfo().actionList
                .first { it.label == context.getString(R.string.keyboard_height_drag_shrink) }

            assertTrue(handle.performAccessibilityAction(grow.id, null))
            assertEquals(1.05f, committed.single(), 0.0001f)
            assertTrue(handle.performAccessibilityAction(shrink.id, null))
            assertEquals(1f, committed.last(), 0.0001f)

            ratio = 1.3f
            assertTrue(handle.performAccessibilityAction(grow.id, null))
            assertEquals(1.3f, ratio, 0.0001f)
            // A step already at the band edge is handled but must not commit again.
            assertEquals(2, committed.size)
            assertEquals(0, cancels)
        }
    }

    @Test fun liftCommitsOnceUsingTheInitialGestureHeight() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
            val start = maxOf(
                slop,
                KeyboardHeightDragHandle.DEADZONE_DP * context.resources.displayMetrics.density
            ) + 5f
            var cancels = 0
            var baseline = 1000
            val committed = mutableListOf<Float>()
            val handle = KeyboardHeightDragHandle(context, { 0 }, { baseline }, { 1f },
                {}, { committed.add(it) }, { cancels++ })
            val down = SystemClock.uptimeMillis()
            fun send(action: Int, y: Float, offset: Long) {
                val event = MotionEvent.obtain(down, down + offset, action, 10f, y, 0)
                try { handle.onTouchEvent(event) } finally { event.recycle() }
            }
            send(MotionEvent.ACTION_DOWN, 0f, 0)
            send(MotionEvent.ACTION_MOVE, start, 20)
            baseline = 500
            send(MotionEvent.ACTION_UP, start + 100f, 40)
            assertEquals(1, committed.size)
            assertEquals(.9f, committed.single(), 0.0001f)
            assertEquals(0, cancels)
        }
    }
}
