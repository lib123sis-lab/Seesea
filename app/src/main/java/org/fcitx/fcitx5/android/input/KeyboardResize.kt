// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import android.view.MotionEvent
import kotlin.math.abs
import org.fcitx.fcitx5.android.input.adaptive.FloatingKeyboardPlacement.Rect
import org.fcitx.fcitx5.android.input.adaptive.FloatingLayoutProfiles.Snapshot
import org.fcitx.fcitx5.android.input.adaptive.OneHandLayout

/** A resize owns exactly one starting layout. Discarding it also discards any uncommitted bounds. */
internal sealed class KeyboardResize(val edges: Int, private val x: Float, private val y: Float) {
    var active = false
        private set

    fun dx(rawX: Float) = rawX - x
    fun dy(rawY: Float) = rawY - y

    fun crossesSlop(rawX: Float, rawY: Float, slop: Int) =
        abs(dx(rawX)) + abs(dy(rawY)) > slop

    fun begin(rawX: Float, rawY: Float, pointers: Int, slop: Int): Boolean {
        if (pointers != 1 || !crossesSlop(rawX, rawY, slop)) return false
        active = true
        return true
    }

    class OneHand(edges: Int, x: Float, y: Float, val original: OneHandLayout, val height: Int) :
        KeyboardResize(edges, x, y)

    class Floating(edges: Int, x: Float, y: Float, val original: Snapshot, val bounds: Rect) :
        KeyboardResize(edges, x, y) {
        var latest: Rect? = null

        // Android may batch moves. The release coordinates are the last sample of the drag.
        fun acceptsPosition(action: Int, pointers: Int) =
            active && pointers == 1 && (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP)
    }
}
