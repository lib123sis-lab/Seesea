// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Keep every OCR line clear, including lines whose translations are placed later. */
internal class PhotoAnnotations(
    private val width: Int,
    private val height: Int,
    lines: List<PhotoText.Line>,
    private val gap: Int
) {
    data class Box(val x: Int, val y: Int, val w: Int, val h: Int) {
        val right get() = x + w
        val bottom get() = y + h
        fun overlaps(other: Box, margin: Int) =
            x < other.right + margin && right + margin > other.x &&
                y < other.bottom + margin && bottom + margin > other.y
    }

    private val sources = lines.map { line ->
        val angle = Math.toRadians(line.degrees.toDouble())
        val c = abs(cos(angle))
        val s = abs(sin(angle))
        val dx = (line.width * c + line.height * s) / 2
        val dy = (line.width * s + line.height * c) / 2
        val left = kotlin.math.floor(line.cx - dx).toInt()
        val top = kotlin.math.floor(line.cy - dy).toInt()
        Box(left, top, kotlin.math.ceil(line.cx + dx).toInt() - left,
            kotlin.math.ceil(line.cy + dy).toInt() - top)
    }
    private val occupied = sources.toMutableList()

    fun place(index: Int, w: Int, h: Int): Box? {
        if (w + 2 * gap > width || h + 2 * gap > height) return null
        val b = sources[index]
        val x = (b.x + (b.w - w) / 2).coerceIn(gap, width - w - gap)
        val y = (b.y + (b.h - h) / 2).coerceIn(gap, height - h - gap)
        val options = listOf(
            Box(b.right + gap, y, w, h),
            Box(x, b.bottom + gap, w, h),
            Box(b.x - w - gap, y, w, h),
            Box(x, b.y - h - gap, w, h),
            // A price column or a note between adjacent rows can obstruct just
            // the centre of the source. Try alignment to each edge before
            // spending a whole extra column on an otherwise sparse page.
            Box(b.x, b.bottom + gap, w, h),
            Box(b.right - w, b.bottom + gap, w, h),
            Box(b.x, b.y - h - gap, w, h),
            Box(b.right - w, b.y - h - gap, w, h)
        )
        return options.firstOrNull { box ->
            box.x >= gap && box.y >= gap && box.right <= width - gap && box.bottom <= height - gap &&
                occupied.none { it.overlaps(box, gap) }
        }?.also(occupied::add)
    }
}
