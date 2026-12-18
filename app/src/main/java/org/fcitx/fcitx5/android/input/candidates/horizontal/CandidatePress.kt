// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration

/** A menu, a drag and a tap are mutually exclusive, including accessibility activation. */
internal class CandidatePress(
    private val view: View,
    private val revision: () -> Long,
    private val bound: () -> Boolean,
    private val open: () -> Unit
) : View.OnTouchListener, Runnable {
    private val slop = ViewConfiguration.get(view.context).scaledTouchSlop.toFloat()
    private var down = false
    private var consumed = false
    private var startX = 0f
    private var startY = 0f
    private var version = 0L

    // A recycled candidate can keep its label while the underlying digit run changes.
    // Capture the current local composition on DOWN and keep that binding through UP.
    var onPress: (() -> Unit)? = null

    fun current() = bound() && (!down || (!consumed && CandidateLongPressIdentity.touchCurrent(version, revision())))

    fun activate() {
        if (!current()) return
        view.removeCallbacks(this)
        consumed = down
        open()
    }

    override fun run() {
        if (down) activate()
    }

    private fun moved(e: MotionEvent): Boolean {
        val dx = e.x - startX
        val dy = e.y - startY
        return dx * dx + dy * dy > slop * slop
    }

    override fun onTouch(v: View, e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                view.removeCallbacks(this)
                down = true
                consumed = false
                version = revision()
                if (bound()) onPress?.invoke()
                startX = e.x
                startY = e.y
                view.postDelayed(this, 400L)
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_POINTER_DOWN -> {
                if (down && !consumed && (e.pointerCount > 1 || moved(e))) {
                    consumed = true
                    view.removeCallbacks(this)
                }
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> {
                val cancel = e.actionMasked == MotionEvent.ACTION_UP && (!down || consumed || moved(e))
                down = false
                view.removeCallbacks(this)
                if (cancel) {
                    // Swallowing UP alone leaves CustomGestureView pressed, including its glass light.
                    val copy = MotionEvent.obtain(e)
                    try {
                        copy.action = MotionEvent.ACTION_CANCEL
                        v.onTouchEvent(copy)
                    } finally {
                        copy.recycle()
                    }
                    return true
                }
            }
        }
        return false
    }
}
