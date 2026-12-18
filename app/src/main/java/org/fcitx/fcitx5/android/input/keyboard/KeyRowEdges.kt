/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/** Pixel edges for a packed row, with a fallback at numerically ambiguous boundaries. */
internal object KeyRowEdges {
    private const val ROUNDING_MARGIN = 0.02

    fun calculate(width: Int, fractions: FloatArray, edges: IntArray): Boolean {
        if (width !in 1..4096 || fractions.isEmpty() || fractions.size > 16) return false
        var fixed = 0.0
        var flexible = 0
        for (fraction in fractions) {
            if (!fraction.isFinite() || fraction < 0f || fraction >= 1f) return false
            if (fraction == 0f) flexible++
            fixed += width * fraction.toDouble()
        }
        val free = width - fixed
        if (free < -ROUNDING_MARGIN) return false
        val flexibleWidth = if (flexible == 0) 0.0 else free.coerceAtLeast(0.0) / flexible
        var position = if (flexible == 0) free / 2 else 0.0
        if (atRoundingBoundary(position)) return false
        edges[0] = position.roundToInt()
        for ((index, fraction) in fractions.withIndex()) {
            position += if (fraction == 0f) flexibleWidth else width * fraction.toDouble()
            if (atRoundingBoundary(position)) return false
            val next = position.roundToInt()
            if (next <= edges[index] || next > width) return false
            edges[index + 1] = next
        }
        return true
    }

    private fun atRoundingBoundary(position: Double): Boolean =
        abs(position - floor(position) - 0.5) <= ROUNDING_MARGIN
}
