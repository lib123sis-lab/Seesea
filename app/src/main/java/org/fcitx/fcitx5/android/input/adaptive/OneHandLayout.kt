// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.adaptive

import kotlin.math.roundToInt
import org.fcitx.fcitx5.android.input.adaptive.CompactKeyboard.Side

/** Fractions of the current docked keyboard, independent of floating dimensions and position. */
internal data class OneHandLayout private constructor(val width: Float, val height: Float) {
    companion object {
        const val DEFAULT = .75f
        const val MIN = .4f
        private fun limit(value: Float) = if (value.isFinite()) value.coerceIn(MIN, 1f) else DEFAULT
        fun of(width: Float = DEFAULT, height: Float = DEFAULT) = OneHandLayout(limit(width), limit(height))
    }

    // Lay out at the virtual width before scaling both axes by the same amount.
    // This lets an edge change a single dimension without stretching letters or icons.
    fun layoutWidth(viewport: Int) = (viewport * width / height).roundToInt().coerceAtLeast(1)

    // Keep the toolbar and letter rows usable even when only one edge is dragged.
    // Check the unscaled row so proportional resizing also works on narrow phones.
    fun fit(viewport: Int, minRowWidth: Int, keepHeight: Boolean = false): OneHandLayout {
        if (viewport <= 0 || minRowWidth <= 0) return this
        val ratio = minRowWidth.coerceAtMost(viewport).toFloat() / viewport
        if (width >= height * ratio) return this
        return if (keepHeight) of(height * ratio, height) else of(width, width / ratio)
    }

    fun left(viewport: Int, renderedWidth: Float, side: Side): Float {
        val travel = (viewport - renderedWidth).coerceAtLeast(0f)
        return when (side) {
            Side.LEFT -> 0f
            Side.CENTER -> travel * .5f
            Side.RIGHT -> travel
        }
    }

    fun resize(side: Side, edges: Int, dx: Float, dy: Float, fullWidth: Int, fullHeight: Int,
               minRowWidth: Int = 0): OneHandLayout {
        if (fullWidth <= 0 || fullHeight <= 0 || !dx.isFinite() || !dy.isFinite()) return this
        val horizontal = when {
            edges and 1 != 0 -> -dx
            edges and 2 != 0 -> dx
            else -> 0f
        }
        val vertical = when {
            edges and 4 != 0 -> -dy
            edges and 8 != 0 -> dy
            else -> 0f
        }
        // Centered resizing moves the opposite edge by the same distance.
        return of(width + horizontal * (if (side == Side.CENTER) 2f else 1f) / fullWidth,
            height + vertical / fullHeight).fit(fullWidth, minRowWidth, keepHeight = vertical == 0f)
    }
}
