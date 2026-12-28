// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.adaptive

/** Normalized position survives viewport changes; only the handle changes it. */
internal object FloatingKeyboardPlacement {
    data class Position(val x: Float = .5f, val y: Float = 1f)
    data class Point(val x: Float, val y: Float)
    data class Bounds(val maxX: Float, val minY: Float, val maxY: Float) {
        fun point(position: Position): Point = Point(fraction(position.x,.5f)*maxX,
            minY+fraction(position.y,1f)*(maxY-minY))
        fun position(x: Float, y: Float): Position = Position(
            if(maxX<=0) .5f else (x/maxX).let { fraction(it,.5f) },
            if(maxY<=minY) 1f else ((y-minY)/(maxY-minY)).let { fraction(it,1f) })
    }
    data class Rect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val width get() = right - left
        val height get() = bottom - top
    }

    /** Keep the wide resize targets along the unused bottom rail. Across the keys and
     * toolbar only the outer rim may intercept a swipe, leaving edge keys usable. */
    fun resizeEdges(x: Float, y: Float, width: Int, height: Int, handle: Rect, rim: Int, rail: Int): Int {
        if (x !in 0f..width.toFloat() || y !in 0f..height.toFloat()) return 0
        if (x in handle.left..handle.right && y in handle.top..handle.bottom) return 0
        val inRail = y >= handle.top
        val edge = if (inRail) rail else rim
        val horizontal = when {
            x <= edge && x <= width - x -> 1
            width - x <= edge -> 2
            else -> 0
        }
        val vertical = when {
            y <= rim && y <= height - y -> 4
            height - y <= edge -> 8
            else -> 0
        }
        return horizontal or vertical
    }
    // The opposite edge remains fixed; resizing never pushes the candidate row offscreen.
    fun resize(start: Rect, edges: Int, dx: Float, dy: Float,
               viewportWidth: Float, minY: Float, maxY: Float,
               minimumWidth: Float, minimumHeight: Float): Rect {
        fun finite(value: Float, fallback: Float) = if (value.isFinite()) value else fallback
        val rightLimit = finite(viewportWidth, 0f).coerceAtLeast(0f)
        val topLimit = finite(minY, 0f).coerceAtLeast(0f)
        val bottomLimit = finite(maxY, topLimit).coerceAtLeast(topLimit)
        // A window or inset can change while a gesture is in flight. Normalize
        // the old rectangle before constructing any ranges, so no edge can be
        // clamped against an invalid or out-of-viewport opposite edge.
        val left = finite(start.left, 0f).coerceIn(0f, rightLimit)
        val right = finite(start.right, left).coerceIn(left, rightLimit)
        val top = finite(start.top, topLimit).coerceIn(topLimit, bottomLimit)
        val bottom = finite(start.bottom, top).coerceIn(top, bottomLimit)
        val moveX = finite(dx, 0f)
        val moveY = finite(dy, 0f)
        val availableWidth = if (edges and 1 != 0) right else rightLimit - left
        val availableHeight = if (edges and 4 != 0) bottom - topLimit else bottomLimit - top
        val minWidth = finite(minimumWidth, 0f).coerceAtLeast(0f).coerceAtMost(availableWidth)
        val minHeight = finite(minimumHeight, 0f).coerceAtLeast(0f).coerceAtMost(availableHeight)
        // Each axis follows its own displacement. A corner therefore changes
        // width and height simultaneously without forcing an aspect ratio.
        return Rect(
            if (edges and 1 != 0) (left + moveX).coerceIn(0f, right - minWidth) else left,
            if (edges and 4 != 0) (top + moveY).coerceIn(topLimit, bottom - minHeight) else top,
            if (edges and 2 != 0) (right + moveX).coerceIn(left + minWidth, rightLimit) else right,
            if (edges and 8 != 0) (bottom + moveY).coerceIn(top + minHeight, bottomLimit) else bottom)
    }
    private fun fraction(value: Float, fallback: Float) = if(value.isFinite()) value.coerceIn(0f,1f) else fallback
    fun bounds(width: Int, height: Int, keyboardWidth: Int, keyboardHeight: Int, preeditHeight: Int, safeBottom: Int): Bounds {
        val maxX=(width.toLong()-keyboardWidth.coerceAtLeast(0)).coerceAtLeast(0).toFloat()
        val maxY=(height.toLong()-safeBottom.coerceAtLeast(0)-keyboardHeight.coerceAtLeast(0)).coerceAtLeast(0).toFloat()
        return Bounds(maxX,preeditHeight.coerceAtLeast(0).toFloat().coerceAtMost(maxY),maxY)
    }
}
