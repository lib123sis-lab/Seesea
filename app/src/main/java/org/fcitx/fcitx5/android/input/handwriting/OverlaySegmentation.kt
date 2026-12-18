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
        for (index in 1 until strokes.size) {
            val stroke = strokes[index]
            val boundary = isBoundary(previous, stroke, charWidth)
            if (boundary) {
                groups += Group(current)
                current = mutableListOf()
            }
            current += stroke
            previous = stroke
        }
        groups += Group(current)
        return groups
    }

    /** True when [next] must start a new character group after [previous]. */
    fun isBoundary(previous: Stroke, next: Stroke, charWidth: Float): Boolean {
        val pause = next.startMs - previous.endMs
        if (pause > PAUSE_MS) return true
        if (charWidth <= 0f) return false
        val from = previous.points.lastOrNull() ?: return true
        val to = next.points.firstOrNull() ?: return true
        val distance = hypot(to.getOrElse(0) { 0f } - from.getOrElse(0) { 0f }, to.getOrElse(1) { 0f } - from.getOrElse(1) { 0f })
        return distance > charWidth * DISTANCE_FACTOR
    }

    /** Convenience wrapper used by the keyboard to estimate a character width from the pad. */
    fun characterWidth(padWidth: Float, padHeight: Float): Float {
        val shorter = minOf(padWidth, padHeight)
        return if (shorter > 0f) shorter * 0.18f else 0f
    }
}
