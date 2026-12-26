// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import org.fcitx.fcitx5.android.data.keycustom.KeyGesture
import org.fcitx.fcitx5.android.input.keyboard.BackspaceRepeatCurve
import kotlin.math.abs

/** A gesture that began on strokes must never continue into the editor. */
internal class InkBackspace(
    private val host: View,
    private val hasInk: () -> Boolean,
    private val remove: () -> Unit,
    private val clear: () -> Unit,
    private val done: () -> Unit,
    private val editorDelete: (() -> Unit)? = null
) : View.OnAttachStateChangeListener {
    init { host.addOnAttachStateChangeListener(this) }
    private val distance = 36f * host.resources.displayMetrics.density
    private var x = 0f
    private var y = 0f
    private var start = 0L
    private var ink = false
    private var repeated = false
    private var blocked = false
    var tracking = false
        private set

    private fun step() {
        if (ink) {
            if (hasInk()) remove()
        } else editorDelete?.invoke()
    }

    private val repeat = object : Runnable {
        override fun run() {
            if (!tracking || blocked || !host.isShown) return
            repeated = true
            step()
            if (tracking && (!ink || hasInk())) {
                host.postDelayed(this, BackspaceRepeatCurve.intervalMs(SystemClock.uptimeMillis() - start))
            }
        }
    }

    /** A customized backspace still needs the source captured at DOWN for native gestures. */
    fun captureSource() {
        cancel()
        ink = hasInk()
        blocked = false
        start = SystemClock.uptimeMillis()
    }

    fun original(gesture: KeyGesture) {
        when (gesture) {
            KeyGesture.TAP -> step()
            KeyGesture.LEFT -> if (ink) clear()
            KeyGesture.HOLD -> {
                tracking = host.isPressed
                if (tracking) repeat.run() else step()
            }
            else -> Unit
        }
    }

    fun touch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancel()
                host.parent?.requestDisallowInterceptTouchEvent(true)
                tracking = true
                ink = hasInk()
                blocked = false
                repeated = false
                x = event.x
                y = event.y
                start = event.eventTime
                host.postDelayed(repeat, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                host.removeCallbacks(repeat)
                blocked = true
                if (event.actionMasked == MotionEvent.ACTION_CANCEL) cancel()
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                if (!tracking) return false
                val left = x - event.x
                val vertical = abs(event.y - y)
                if (!blocked && left >= distance && left > vertical) {
                    blocked = true
                    host.removeCallbacks(repeat)
                    if (ink) clear()
                } else if (!blocked && (vertical > distance || left < -distance)) {
                    blocked = true
                    host.removeCallbacks(repeat)
                }
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    if (!blocked && !repeated) step()
                    cancel()
                    done()
                }
            }
        }
        return true
    }

    fun cancel() {
        if (tracking) host.parent?.requestDisallowInterceptTouchEvent(false)
        tracking = false
        host.removeCallbacks(repeat)
    }
    override fun onViewDetachedFromWindow(v: View) = cancel()
    override fun onViewAttachedToWindow(v: View) = Unit
}
