// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.data.keycustom.KeyGesture
import org.fcitx.fcitx5.android.data.keycustom.TapSequence
import kotlin.math.abs

internal object KeyGesturePolicy {
    const val DOUBLE_TAP_MS = TapSequence.INTERVAL_MS

    val diagonals = setOf(KeyGesture.UP_LEFT, KeyGesture.UP_RIGHT, KeyGesture.DOWN_LEFT, KeyGesture.DOWN_RIGHT)

    /** An unbound diagonal must not take away an existing cursor, delete or symbol swipe. */
    internal fun diagonalLane(dx: Float, dy: Float, gestures: Set<KeyGesture>): KeyGesture? {
        if (gestures.isEmpty() || dx == 0f || dy == 0f) return null
        val x = abs(dx)
        val y = abs(dy)
        if (x > y * 2 || y > x * 2) return null
        return when {
            dy < 0 && dx < 0 -> KeyGesture.UP_LEFT
            dy < 0 -> KeyGesture.UP_RIGHT
            dx < 0 -> KeyGesture.DOWN_LEFT
            else -> KeyGesture.DOWN_RIGHT
        }.takeIf { it in gestures }
    }

    fun diagonal(dx: Float, dy: Float, density: Float, gestures: Set<KeyGesture>): KeyGesture? =
        if (maxOf(abs(dx), abs(dy)) >= 20f * density) diagonalLane(dx, dy, gestures) else null

    /** Claim a single movement. Short strokes inside a configured diagonal are still pending. */
    fun direction(
        dx: Float, dy: Float, density: Float, preciseX: Boolean,
        gestures: Set<KeyGesture> = emptySet()
    ): KeyGesture? {
        val x = abs(dx)
        val y = abs(dy)
        diagonalLane(dx, dy, gestures)?.let { return it.takeIf { maxOf(x, y) >= 20f * density } }
        val threshold = density * (if (preciseX) CursorDragPolicy.SPACE_SWIPE_THRESHOLD_DP else 24f)
        return when {
            x >= threshold && x > y -> if (dx < 0) KeyGesture.LEFT else KeyGesture.RIGHT
            y >= density * 24f && y > x * 1.25f -> if (dy < 0) KeyGesture.UP else KeyGesture.DOWN
            else -> null
        }
    }
}
