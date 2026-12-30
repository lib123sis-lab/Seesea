// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import kotlin.math.hypot

/**
 * Pure character-boundary detector for overlay writing (叠写).
 *
 * Overlay writing lets the user keep writing without waiting for a recognition round after every
 * single glyph. Splitting the ink into characters therefore has to be inferred from the strokes
 * themselves. Two signals are used, both deliberately conservative:
 *
 *  1. a pen-up pause longer than [PAUSE_MS] between two strokes;
 *  2. a stroke that starts farther than [DISTANCE_FACTOR] character widths away from the end of
 *     the previous stroke (the pen was lifted and moved to the next character).
 *
 * A boundary is created when either condition holds. Coordinates are in the same unit as the
 * stroke points (dp for [InkPad] snapshots); [charWidth] must use the same unit.
 *
 * The function is allocation-light and side-effect free so it can be unit tested on the JVM and
 * reused by diagnostics tooling.
 */
internal object OverlaySegmentation {

    /** Pen-up pause that counts as a character boundary. */
    const val PAUSE_MS = 400L

    // Only completed gaps count. A long break cannot lengthen its own threshold.
    fun pauseMs(strokes: List<Stroke>): Long {
        if (strokes.size < 3) return PAUSE_MS
        val gaps = LongArray(6)
        var count = 0
        for (i in maxOf(1, strokes.size - 6) until strokes.size) {
            val gap = strokes[i].startMs - strokes[i - 1].endMs
            if (gap in 25L..650L) gaps[count++] = gap
        }
        if (count < 2) return PAUSE_MS
        gaps.sort(0, count)
        val median = gaps[(count - 1) / 2]
        // Allow a little more time after a slow, deliberate stroke.
        val last = strokes.last()
        val dwell = ((last.endMs - last.startMs - 350L) / 4).coerceIn(0L, 120L)
        return ((median * 2 + 80L).coerceAtLeast(PAUSE_MS) + dwell).coerceAtMost(900L)
    }

    /** Horizontal/vertical jump, in character widths, that counts as a boundary. */
    const val DISTANCE_FACTOR = 1.2f

    /** One pen-down..pen-up stroke, as stored by [InkPad]. */
    data class Stroke(val points: List<FloatArray>, val startMs: Long, val endMs: Long)

    /** A group of strokes that belongs to the same character. */
    data class Group(val strokes: List<Stroke>) {
        val startMs: Long get() = strokes.first().startMs
        val endMs: Long get() = strokes.maxOf { it.endMs }
    }

    /**
     * Splits [strokes] into character groups.
     *
     * @param strokes strokes in drawing order; may be empty.
     * @param charWidth expected character width in the same unit as the points; values <= 0
     *   disable the distance signal (pause is still honoured).
     */
    fun segment(strokes: List<Stroke>, charWidth: Float): List<Group> {
        if (strokes.isEmpty()) return emptyList()
        val groups = mutableListOf<Group>()
        var current = mutableListOf(strokes.first())
        var previous = strokes.first()
        var bounds = Bounds().apply { include(previous) }
        for (index in 1 until strokes.size) {
            val stroke = strokes[index]
            val timeout = pauseMs(current)
            // A short pen lift from one edge to the next can miss the distance
            // threshold even when the new stroke is outside the complete glyph.
            val boundary = (isBoundary(previous, stroke, charWidth, timeout) ||
                (current.size >= 2 && bounds.startsNextColumn(stroke, charWidth))) &&
                !bounds.continuesGlyph(current.size, stroke, strokes.getOrNull(index + 1),
                    charWidth, stroke.startMs - previous.endMs, timeout)
            if (boundary) {
                groups += Group(current)
                current = mutableListOf()
                bounds = Bounds()
            }
            bounds.include(stroke)
            current += stroke
            previous = stroke
        }
        groups += Group(current)
        return groups
    }

    private class Bounds {
        var left = Float.MAX_VALUE
        var right = -left
        var top = left
        var bottom = right

        fun include(stroke: Stroke) {
            for (p in stroke.points) {
                if (p.size < 2) continue
                left = minOf(left, p[0])
                right = maxOf(right, p[0])
                top = minOf(top, p[1])
                bottom = maxOf(bottom, p[1])
            }
        }

        fun startsNextColumn(next: Stroke, width: Float): Boolean {
            if (width <= 0f || next.points.isEmpty()) return false
            val span = maxOf(width, bottom - top)
            return bottom - top >= width * .6f && right - left >= span * .72f &&
                next.points.all { it.size >= 2 && it[0] > right + span * .22f }
        }
    }

    // Compare the ink already on the pad, not just the last pen-up and next pen-down.
    // A long intentional pause still supports writing successive characters in place.
    private fun Bounds.continuesGlyph(
        count: Int, next: Stroke, following: Stroke?, width: Float, gap: Long, timeout: Long
    ): Boolean {
        if (width <= 0f || next.points.isEmpty() || gap > timeout + 280L) return false
        if (right < left) return false
        val span = maxOf(right - left, bottom - top)
        if (span < width * .25f) return false
        var x0 = Float.MAX_VALUE
        var y0 = x0
        var x1 = -x0
        var y1 = x1
        for (p in next.points) {
            if (p.size < 2) return false
            x0 = minOf(x0, p[0])
            x1 = maxOf(x1, p[0])
            y0 = minOf(y0, p[1])
            y1 = maxOf(y1, p[1])
        }
        val dx = maxOf(x0 - right, left - x1, 0f)
        val dy = maxOf(y0 - bottom, top - y1, 0f)
        val scale = maxOf(width, span)
        // A short upper bar can sit well above a longer lower bar (二).
        // For a slow pen lift require evidence of a subsequent new column.
        val lowerWidth = x1 - x0
        if (count == 1 && bottom - top <= .12f * span &&
            lowerWidth in (1.2f * span)..(2f * span) && y1 - y0 <= .12f * lowerWidth &&
            x0 <= left && x1 >= right && y0 > bottom && dy <= .85f * lowerWidth &&
            kotlin.math.abs(x0 + x1 - left - right) <= .24f * lowerWidth) {
            if (following == null) return gap <= timeout
            if (following.points.isNotEmpty() &&
                following.points.all { it.size >= 2 && it[0] > x1 + .14f * lowerWidth }) return true
        }
        // A stacked box (昌) may start below a completed top half after a pause.
        // Require a left downstroke followed promptly by an aligned roof, not
        // merely a short vertical gap between independent characters.
        if (gap > timeout && count >= 3 && following != null &&
            right - left >= .9f * span && bottom - top in .30f * span.. .76f * span &&
            y0 >= bottom && dy <= .24f * span && y1 - y0 in .35f * span.. .86f * span &&
            x1 - x0 <= .13f * span && x0 - left in -.24f * span.. .12f * span &&
            following.startMs - next.endMs in 0L..240L && following.points.size >= 2) {
            val roof = Bounds().apply { include(following) }
            if (roof.left - x0 in -.12f * span.. .16f * span &&
                roof.right - right in -.18f * span.. .26f * span &&
                roof.top - y0 in -.14f * span.. .14f * span && roof.bottom <= y1 + .16f * span)
                return true
        }
        // A brief hesitation between narrow left and right radicals (明, 好).
        // Require aligned, nearly full-height ink and a compact combined box.
        if (gap > timeout && right - left < .61f * span && x0 >= right &&
            dx <= .24f * span && x1 - left <= 1.27f * span &&
            minOf(bottom, y1) - maxOf(top, y0) >= .46f * span &&
            maxOf(bottom, y1) - minOf(top, y0) <= 1.3f * span) return true
        // A right radical can start with a short horizontal (e.g. 休).
        // Require its next stroke to cross the bar and continue down the
        // right-hand side, never bridging a second pause or a distant glyph.
        if (gap > timeout && count >= 2 && following != null &&
            right - left <= .52f * span && x0 >= right && dx <= .20f * span &&
            x1 - x0 in (.25f * span)..(.77f * span) && x1 - left <= 1.22f * span &&
            y1 - y0 <= .14f * span && y0 - top in (-.08f * span)..(.46f * span) &&
            following.startMs - next.endMs in 0L..240L && following.points.size >= 2) {
            val stem = Bounds().apply { include(following) }
            if (stem.left >= x0 && stem.right <= x1 && stem.right - stem.left <= .23f * span &&
                stem.top <= y1 && stem.top >= top - .18f * span &&
                stem.bottom >= top + .65f * span && stem.bottom <= bottom + .22f * span) return true
        }
        if (gap > timeout) return dx == 0f && dy == 0f &&
            (right - left < width * .6f || bottom - top < width * .6f ||
                (x0 >= left && x1 <= right && y0 >= top && y1 <= bottom))
        val combinedWidth = maxOf(right, x1) - minOf(left, x0)
        val combinedHeight = maxOf(bottom, y1) - minOf(top, y0)
        // Parallel bars of 天, 二 or 三 can be separated by more than a third
        // of the first bar's width. Require overlap and a quick return below it.
        if (count == 1 && bottom - top < span * .15f && y1 - y0 < span * .2f &&
            y0 > bottom && dy <= span * .6f && minOf(x1, right) - maxOf(x0, left) >= span * .68f &&
            combinedWidth <= span * 1.9f) return true
        // A clear gap after a square character still starts the next glyph.
        if (count >= 2 && right - left >= scale * .72f && bottom - top >= scale * .72f &&
            x0 > right + scale * .22f) return false
        return (dx == 0f && dy == 0f) ||
            (dx <= scale * .36f && dy <= scale * .36f &&
                maxOf(combinedWidth, combinedHeight) <= scale * 1.35f)
    }

    /** True when [next] must start a new character group after [previous]. */
    fun isBoundary(previous: Stroke, next: Stroke, charWidth: Float, pauseMs: Long = PAUSE_MS): Boolean {
        val pause = next.startMs - previous.endMs
        if (pause > pauseMs) return true
        if (charWidth <= 0f) return false
        val from = previous.points.lastOrNull() ?: return true
        val to = next.points.firstOrNull() ?: return true
        val distance = hypot(to.getOrElse(0) { 0f } - from.getOrElse(0) { 0f }, to.getOrElse(1) { 0f } - from.getOrElse(1) { 0f })
        if (distance <= charWidth * DISTANCE_FACTOR) return false
        // A long pen lift inside one glyph (e.g. horizontal then vertical)
        // may span multiple estimated widths. Check both stroke bounds.
        val a = Bounds().apply { include(previous) }
        val b = Bounds().apply { include(next) }
        val gap = charWidth * .18f
        return maxOf(a.left, b.left) - minOf(a.right, b.right) > gap ||
            maxOf(a.top, b.top) - minOf(a.bottom, b.bottom) > gap
    }

    /** Convenience wrapper used by the keyboard to estimate a character width from the pad. */
    fun characterWidth(padWidth: Float, padHeight: Float): Float {
        val shorter = minOf(padWidth, padHeight)
        return if (shorter > 0f) shorter * 0.18f else 0f
    }
}
