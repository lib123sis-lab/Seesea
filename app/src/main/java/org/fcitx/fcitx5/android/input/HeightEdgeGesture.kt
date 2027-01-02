/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input

import android.view.View
import android.view.MotionEvent
import org.fcitx.fcitx5.android.input.keyboard.KeyGesturePolicy
import org.fcitx.fcitx5.android.input.keyboard.KeyboardHeightDragHandle
import org.fcitx.fcitx5.android.input.keyboard.KeyboardHeightDragPolicy
import org.fcitx.fcitx5.android.input.keyboard.KeyboardHeightDragPolicy.EdgeIntent

internal class HeightEdgeGesture(
    private val view: View,
    private val keyboardHeightDragHandle: KeyboardHeightDragHandle,
    private val touchSlopPx: Int,
    private val mainKeyboard: () -> Boolean,
    private val hit: (MotionEvent) -> Boolean,
    private val cancelChild: (MotionEvent) -> Unit,
) {
    val waiting get() = heightEdge == EdgeIntent.WAIT
    private var heightEdge = EdgeIntent.PASS
    private var heightEdgeX = 0f
    private var heightEdgeY = 0f

    fun cancel() {
        val active = heightEdge == EdgeIntent.RESIZE
        heightEdge = EdgeIntent.PASS
        if (active) {
            view.parent?.requestDisallowInterceptTouchEvent(false)
            keyboardHeightDragHandle.cancelDrag()
        }
    }

    // Toolbar controls can disallow parent interception on DOWN. Observe their stream
    // here and cancel the child only after a clear vertical drag wins.
    fun dispatch(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            cancel()
            if (!hit(event)) return false
            heightEdge = EdgeIntent.WAIT
            heightEdgeX = event.rawX
            heightEdgeY = event.rawY
            return false
        }
        if (heightEdge == EdgeIntent.PASS) return false
        if (action == MotionEvent.ACTION_CANCEL || event.pointerCount != 1 || !mainKeyboard()) {
            val active = heightEdge == EdgeIntent.RESIZE
            cancel()
            return active
        }
        if (heightEdge == EdgeIntent.WAIT) {
            if (action != MotionEvent.ACTION_MOVE) {
                heightEdge = EdgeIntent.PASS
                return false
            }
            val dy = event.rawY - heightEdgeY
            heightEdge = KeyboardHeightDragPolicy.edgeIntent(event.rawX - heightEdgeX, dy, touchSlopPx,
                event.eventTime - event.downTime, KeyGesturePolicy.LONG_PRESS_MS)
            if (heightEdge != EdgeIntent.RESIZE) return false
            val cancel = MotionEvent.obtain(event)
            cancel.action = MotionEvent.ACTION_CANCEL
            try { cancelChild(cancel) } finally { cancel.recycle() }
            view.parent?.requestDisallowInterceptTouchEvent(true)
            keyboardHeightDragHandle.beginDrag(heightEdgeY + if (dy < 0f) -touchSlopPx else touchSlopPx)
        }
        if (action == MotionEvent.ACTION_UP) {
            heightEdge = EdgeIntent.PASS
            view.parent?.requestDisallowInterceptTouchEvent(false)
            keyboardHeightDragHandle.dragTo(event.rawY, commit = true)
        } else if (action == MotionEvent.ACTION_MOVE) {
            keyboardHeightDragHandle.dragTo(event.rawY)
        }
        return true
    }

}
