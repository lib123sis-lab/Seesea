// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import kotlin.math.roundToInt

/** Use real key rectangles so gaps never dispatch a touch to a neighbouring letter. */
internal object SplitRowGeometry {
    fun place(width: Int, inset: Int, density: Float, fractions: FloatArray,
              space: Int, left: IntArray, right: IntArray): Boolean {
        // Negative entries are hidden. A mirrored space, when present, is the last child.
        val count = fractions.size - if (space >= 0) 1 else 0
        if (count < 2 || width < count || inset < 0 || inset >= width) return false
        var visible = 0
        var fixed = 0f
        var flex = 0
        for (i in 0 until count) {
            val value = fractions[i]
            if (value < 0f) continue
            visible++
            if (value > 0f) fixed += value else flex++
        }
        if (visible < 2) return false
        val total = width + inset
        val gap = (total * when {
            total >= density * 720 -> .24f
            total >= density * 520 -> .18f
            else -> .095f
        }).roundToInt().coerceIn(1, width / 2)
        val center = (total - gap) / 2 - inset
        if (center < count || width - center - gap < count) return false
        val fill = if (flex > 0) ((1f - fixed) / flex).coerceAtLeast(.08f) else 0f
        val second = if (space >= 0) count else -1
        val cut = if (space >= 0) space + 1 else (count + 1) / 2
        fun weight(i: Int): Float = when {
            i == space || i == second -> (fill / 2).coerceAtLeast(.12f)
            fractions[i] < 0 -> 0f
            fractions[i] == 0f -> fill
            else -> fractions[i]
        }
        var a = 0f
        var b = if (second >= 0) weight(second) else 0f
        for (i in 0 until count) if (i < cut) a += weight(i) else b += weight(i)
        if (a <= 0f || b <= 0f) return false
        // Derive every edge from a cumulative fraction to avoid accumulating pixel rounding.
        var sum = 0f
        for (i in 0 until cut) {
            left[i] = (sum * center / a).roundToInt()
            sum += weight(i)
            right[i] = (sum * center / a).roundToInt()
        }
        val start = center + gap
        sum = 0f
        for (index in (if (second >= 0) cut - 1 else cut) until count) {
            val i = if (index < cut) second else index
            left[i] = start + (sum * (width - start) / b).roundToInt()
            sum += weight(i)
            right[i] = start + (sum * (width - start) / b).roundToInt()
        }
        return true
    }
}
