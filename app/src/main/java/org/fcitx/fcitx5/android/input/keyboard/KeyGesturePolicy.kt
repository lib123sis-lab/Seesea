// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.data.keycustom.KeyGesture
import org.fcitx.fcitx5.android.data.keycustom.TapSequence
import kotlin.math.abs

internal object KeyGesturePolicy {
    const val LONG_PRESS_MS = 300L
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

    /** Space and delete also move the cursor or selection. Match their shorter horizontal drag in previews. */
    fun direction(
        dx: Float, dy: Float, density: Float, space: Boolean, backspace: Boolean, gestures: Set<KeyGesture>
    ) = direction(dx, dy, density, space || backspace, gestures)

    fun direction(
        dx: Float, dy: Float, density: Float, preciseX: Boolean,
        gestures: Set<KeyGesture> = emptySet()
    ) = resolve(
        dx, dy, density, gestures,
        horizontalMin = density * (if (preciseX) CursorDragPolicy.SPACE_SWIPE_THRESHOLD_DP else 24f),
        verticalMin = density * 24f,
        horizontalRatio = 1f, verticalRatio = 1.25f,
    )

    /** Keyboard and toolbar share the diagonal lane. Keep a short assigned diagonal pending
     * rather than falling through to a more sensitive horizontal or vertical action. */
    fun resolve(
        dx: Float, dy: Float, density: Float, gestures: Set<KeyGesture>,
        horizontalMin: Float, verticalMin: Float, horizontalRatio: Float, verticalRatio: Float,
    ): KeyGesture? {
        val x = abs(dx)
        val y = abs(dy)
        diagonalLane(dx, dy, gestures)?.let { return it.takeIf { maxOf(x, y) >= 20f * density } }
        return when {
            x >= horizontalMin && x > y * horizontalRatio -> if (dx < 0) KeyGesture.LEFT else KeyGesture.RIGHT
            y >= verticalMin && y > x * verticalRatio -> if (dy < 0) KeyGesture.UP else KeyGesture.DOWN
            else -> null
        }
    }
}
