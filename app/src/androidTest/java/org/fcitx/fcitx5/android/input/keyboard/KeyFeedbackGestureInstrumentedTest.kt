// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exercises real touch dispatch with captured feedback; no vibration, sound or preference writes. */
class KeyFeedbackGestureInstrumentedTest {
    private class Owner : LifecycleOwner {
        private val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
        fun start() { registry.currentState = Lifecycle.State.RESUMED }
        fun stop() { registry.currentState = Lifecycle.State.DESTROYED }
    }

    private class CapturingView(context: Context) : CustomGestureView(context) {
        val haptics = mutableListOf<Pair<Boolean, Boolean>>()
        var sounds = 0
        override fun emitKeyHaptic(longPress: Boolean, keyUp: Boolean) {
            haptics += longPress to keyUp
        }
        override fun emitKeySound() { sounds++ }
    }

    private fun touch(view: CapturingView, action: Int) {
        val now = SystemClock.uptimeMillis()
        MotionEvent.obtain(now, now, action, 20f, 20f, 0).also {
            try { view.onTouchEvent(it) } finally { it.recycle() }
        }
    }

    @Test fun releaseUsesKeyUpFeedbackAndCancelDoesNot() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val view = CapturingView(instrumentation.targetContext).apply { layout(0, 0, 100, 100) }
            var clicks = 0
            view.setOnClickListener { clicks++ }
            touch(view, MotionEvent.ACTION_DOWN)
            assertEquals(listOf(false to false), view.haptics)
            assertEquals(0, clicks)
            touch(view, MotionEvent.ACTION_UP)
            assertEquals(listOf(false to false, false to true), view.haptics)
            assertEquals(1, view.sounds)
            assertEquals(1, clicks)
            view.haptics.clear()
            touch(view, MotionEvent.ACTION_DOWN)
            touch(view, MotionEvent.ACTION_CANCEL)
            assertEquals(listOf(false to false), view.haptics)
            assertEquals(2, view.sounds)
            assertEquals(1, clicks)
        }
    }

    @Test fun longPressStillUsesLongFeedbackBeforeKeyUp() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val fired = CountDownLatch(1)
        lateinit var view: CapturingView
        lateinit var owner: Owner
        instrumentation.runOnMainSync {
            owner = Owner().apply { start() }
            view = CapturingView(instrumentation.targetContext).apply {
                setViewTreeLifecycleOwner(owner)
                layout(0, 0, 100, 100)
                setOnLongClickListener { fired.countDown(); true }
            }
            touch(view, MotionEvent.ACTION_DOWN)
        }
        try {
            assertTrue("long press did not fire", fired.await(3, TimeUnit.SECONDS))
            instrumentation.runOnMainSync {
                touch(view, MotionEvent.ACTION_UP)
                assertEquals(listOf(false to false, true to false, false to true), view.haptics)
                assertEquals(1, view.sounds)
            }
        } finally {
            instrumentation.runOnMainSync { owner.stop() }
        }
    }
}
