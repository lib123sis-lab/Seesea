// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.ui.main.MainActivity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Exercises the real backspace listener; does not emulate an editor or prove device behavior. */
class BackspaceCancelInstrumentedTest {
    @get:Rule val activityRule = ActivityTestRule(MainActivity::class.java)

    private fun swipe(terminal: Int, distanceDp: Float = 12f): List<KeyAction> {
        val actions = mutableListOf<KeyAction>()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val activity = activityRule.activity
            val host = FrameLayout(activity)
            activity.addContentView(host, ViewGroup.LayoutParams(900, 600))
            try {
                val keyboard = TextKeyboard(activity, ThemeManager.activeTheme)
                keyboard.keyActionListener = KeyActionListener { action, _ -> actions.add(action) }
                host.addView(keyboard, FrameLayout.LayoutParams(900, 600))
                host.measure(View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY))
                host.layout(0, 0, 900, 600)
                val backspace = keyboard.backspace
                val density = activity.resources.displayMetrics.density
                val x = backspace.width / 2f
                val y = backspace.height / 2f
                val now = SystemClock.uptimeMillis()
                fun send(type: Int, at: Long, pos: Float) {
                    val event = MotionEvent.obtain(now, at, type, pos, y, 0)
                    try { backspace.onTouchEvent(event) } finally { event.recycle() }
                }
                send(MotionEvent.ACTION_DOWN, now, x)
                send(MotionEvent.ACTION_MOVE, now + 20, x - distanceDp * density)
                send(terminal, now + 40, x - distanceDp * density)
            } finally {
                (host.parent as? ViewGroup)?.removeView(host)
            }
        }
        return actions
    }

    @Test fun cancellingSwipeNeverDispatchesDelete() {
        val actions = swipe(MotionEvent.ACTION_CANCEL)
        assertTrue(actions.any { it is KeyAction.MoveSelectionAction })
        assertTrue(actions.any { it is KeyAction.CancelBackspaceGestureAction })
        assertFalse(actions.any { it is KeyAction.DeleteSelectionAction || it is KeyAction.ClearAllTextAction })
    }

    @Test fun releasingSwipeStillDispatchesDelete() {
        val actions = swipe(MotionEvent.ACTION_UP)
        assertTrue(actions.any { it is KeyAction.MoveSelectionAction })
        assertTrue(actions.any { it is KeyAction.DeleteSelectionAction })
        assertFalse(actions.any { it is KeyAction.CancelBackspaceGestureAction })
    }

    @Test fun cancellingPendingClearAllDoesNotClear() {
        val actions = swipe(MotionEvent.ACTION_CANCEL, 30f)
        assertTrue(actions.any { it is KeyAction.CancelBackspaceGestureAction })
        assertFalse(actions.any { it is KeyAction.DeleteSelectionAction || it is KeyAction.ClearAllTextAction })
    }
}
