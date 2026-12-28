// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import kotlin.math.roundToInt
import org.fcitx.fcitx5.android.ui.common.ContrastCheck

/** Keep opacity per role, including completely transparent keys. */
internal fun Int.withAccent(color: Int): Int = (this and -0x1000000) or (color and 0x00ffffff)

internal fun Theme.accentInkOn(surface: Int, fallback: Int): Int {
    val color = (this as? Theme.Runtime)?.accent?.color ?: return fallback
    return ContrastCheck.readableTint(color, surface)
}

internal class KeyboardAccent(source: Theme, val color: Int) {
    // The swatch is the theme seed. Use it directly for actions, at quieter levels for surfaces.
    // Base all blends on the original palette, so dragging never compounds the previous tint.
    val deck = surface(source.backgroundColor, source.keyTextColor, 32)
    val keyboard = surface(source.keyboardColor, source.keyTextColor, 32)
    val bar = surface(source.barColor, source.candidateTextColor, 36)
    val letter = surface(source.keyBackgroundColor, source.keyTextColor, 18)
    val function = surface(source.altKeyBackgroundColor, source.altKeyTextColor, 32)
    val space = surface(source.spaceBarColor, source.keyTextColor, 24)
    val popup = surface(source.popupBackgroundColor, source.popupTextColor, 30)
    val clipboard = surface(source.clipboardEntryColor, source.keyTextColor, 18)
    val action = source.accentKeyBackgroundColor.withAccent(color)
    val actionInk = readable(source.accentKeyTextColor)
    val selection = source.genericActiveBackgroundColor.withAccent(color)
    val selectionInk = readable(source.genericActiveForegroundColor)
    val highlight = source.keyPressHighlightColor.withAccent(color)

    private fun surface(base: Int, ink: Int, percent: Int): Int {
        if (base ushr 24 == 0) return base
        val minimum = minOf(ContrastCheck.AA_NORMAL, ContrastCheck.ratio(ink, base))
        for (amount in percent downTo 1 step 4) {
            val next = ContrastCheck.mix(base, color, amount)
            if (ContrastCheck.ratio(ink, next) >= minimum) return next
        }
        return base
    }

    private fun readable(preferred: Int): Int = when {
        preferred ushr 24 == 255 && ContrastCheck.isReadable(preferred, color) -> preferred
        ContrastCheck.isReadable(-1, color) -> -1
        else -> -0x1000000
    }
}

/** The source colour stays fixed while the user changes its lightness and chroma. */
internal data class ThemeTint(val color: Int, val shade: Int = 0, val rich: Int = 0) {
    /** Each swatch keeps its own lightness and chroma. */
    fun adjustedColor(): Int {
        if (shade == 0 && rich == 0) return color
        val light = shade.coerceIn(-100, 100) * .0045
        val chroma = 1.0 + rich.coerceIn(-100, 100) * .01
        val gray = .2126 * channel(color, 0) + .7152 * channel(color, 1) + .0722 * channel(color, 2)
        var result = color and -0x1000000
        for (i in 0..2) {
            val saturated = (gray + (channel(color, i) - gray) * chroma).coerceIn(0.0, 255.0)
            val v = if (light > 0) saturated + (255 - saturated) * light else saturated * (1 + light)
            result = result or (v.roundToInt().coerceIn(0, 255) shl (16 - 8 * i))
        }
        return result
    }

    companion object {
        private const val LIMIT = 4
        private const val MERGE_SQ = 52 * 52
        private fun channel(rgb: Int, i: Int) = rgb ushr (16 - 8 * i) and 255
        private fun distance(a: Int, b: Int): Int {
            var total = 0
            for (i in 0..2) {
                val d = channel(a, i) - channel(b, i)
                total += d * d
            }
            return total
        }

        /** Cluster a downsampled poster. Transparent pixels and tiny colour speckles do not get a swatch. */
        fun dominant(pixels: IntArray): List<Int> {
            val histogram = mutableMapOf<Int, Cluster>()
            for (color in pixels) {
                if (color ushr 24 < 64) continue
                histogram.getOrPut(color and 0xf0f0f0) { Cluster() }.add(color)
            }
            val groups = mutableListOf<Cluster>()
            for (sample in histogram.values.sortedByDescending { it.count }) {
                val rgb = sample.rgb
                val near = groups.minByOrNull { distance(it.rgb, rgb) }
                if (near != null && distance(near.rgb, rgb) < MERGE_SQ) near.add(rgb, sample.count)
                else groups.add(sample)
            }
            val ordered = groups.sortedByDescending { it.count }
            val picked = mutableListOf<Int>()
            val threshold = groups.sumOf { it.count } / 200
            for (group in ordered) {
                if (picked.size == LIMIT || group.count < threshold) break
                val rgb = group.rgb
                if (picked.none { distance(it, rgb) < MERGE_SQ }) picked.add(rgb)
            }
            return picked
        }

        private class Cluster {
            var count = 0
            private val sums = LongArray(3)
            fun add(color: Int, n: Int = 1) {
                for (i in 0..2) sums[i] += channel(color, i).toLong() * n
                count += n
            }
            val rgb: Int get() {
                var value = -0x1000000
                for (i in 0..2) value = value or (((sums[i] + count / 2) / count).toInt() shl (16 - i * 8))
                return value
            }
        }
    }
}
