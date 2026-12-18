// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import org.fcitx.fcitx5.android.core.FcitxKeyMapping
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.ui.main.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Verifies gesture dispatch, not editor-specific cursor behavior. */
class SpaceSwipeInstrumentedTest {
    @get:Rule val activityRule = ActivityTestRule(MainActivity::class.java)

    private fun gesture(distanceDp: Float): List<KeyAction> {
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
                val space = keyboard.space
                val x = space.width / 2f
                val y = space.height / 2f
                val now = SystemClock.uptimeMillis()
                fun send(type: Int, at: Long, pos: Float) {
                    val event = MotionEvent.obtain(now, at, type, pos, y, 0)
                    try { space.onTouchEvent(event) } finally { event.recycle() }
                }
                send(MotionEvent.ACTION_DOWN, now, x)
                if (distanceDp != 0f) send(MotionEvent.ACTION_MOVE, now + 20,
                    x + distanceDp * activity.resources.displayMetrics.density)
                send(MotionEvent.ACTION_UP, now + 40,
                    x + distanceDp * activity.resources.displayMetrics.density)
            } finally {
                (host.parent as? ViewGroup)?.removeView(host)
            }
        }
        return actions
    }

    @Test fun swipeLeftAndRightDispatchCorrectKeysWithoutSpace() {
        val left = gesture(-12f).filterIsInstance<KeyAction.SymAction>()
        val right = gesture(12f).filterIsInstance<KeyAction.SymAction>()
        assertTrue(left.isNotEmpty())
        assertTrue(right.isNotEmpty())
        assertTrue(left.all { it.sym.sym == FcitxKeyMapping.FcitxKey_Left })
        assertTrue(right.all { it.sym.sym == FcitxKeyMapping.FcitxKey_Right })
    }

    @Test fun tapStillProducesSpace() {
        val actions = gesture(0f).filterIsInstance<KeyAction.SymAction>()
        assertEquals(1, actions.size)
        assertEquals(FcitxKeyMapping.FcitxKey_space, actions.single().sym.sym)
    }
}
