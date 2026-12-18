// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.bar


/**
 * D-13: the live backdrop gets stronger blur while the host text hidden behind the keyboard is
 * dense, and stays light while that area is mostly empty background.
 *
 * [strength] and [edgeDensity] are deliberately pure: no Android types, no allocations per pixel
 * beyond the caller's sample buffer, so the policy can be pinned by JVM unit tests. The bitmap
 * sampler below is the only Android-facing part and is not covered by JVM tests.
 */
internal object AdaptiveBackdropBlur {

    /** Current fixed radius; also the fallback when the host pixels cannot be analysed. */
    const val BASE_RADIUS_DP = 12f

    /** Dense text may need a little more blur, an empty background a little less. */
    const val MIN_RADIUS_DP = 8f
    const val MAX_RADIUS_DP = 20f

    /**
     * Edge ratios measured on a ~24x16 luma grid of a phone-sized host window:
     * flat background 0.00-0.02, sparse labels around 0.03-0.06, a paragraph or a list of text
     * usually 0.10-0.30. Everything at or below [LOW_DENSITY] keeps the minimum radius,
     * everything at or above [HIGH_DENSITY] reaches the maximum.
     */
    const val LOW_DENSITY = 0.02f
    const val HIGH_DENSITY = 0.16f

    /** Default per-channel luma distance that counts as a text edge. */
    const val EDGE_THRESHOLD = 20

    /**
     * Map a neighbour-contrast ratio to 0..1 strength. Smoothstep keeps both ends flat so one
     * extra glyph cannot visibly change the radius, and non-finite input is treated as empty.
     */
    fun strength(
        density: Float,
        low: Float = LOW_DENSITY,
        high: Float = HIGH_DENSITY
    ): Float {
        if (!density.isFinite()) return 0f
        if (high <= low) return if (density >= high) 1f else 0f
        val t = ((density - low) / (high - low)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    fun radiusDp(density: Float): Float = MIN_RADIUS_DP + (MAX_RADIUS_DP - MIN_RADIUS_DP) * strength(density)

    /**
     * Radius in raw pixels for [RenderEffect.createBlurEffect]. `null` or non-finite density
     * (analysis unavailable, tiny bitmap) falls back to the previous fixed [BASE_RADIUS_DP].
     */
    fun radiusPx(density: Float?, displayDensity: Float): Float {
        val dp = if (density == null || !density.isFinite()) BASE_RADIUS_DP else radiusDp(density)
        return dp * displayDensity
    }

    /** Rec. 601 luma; cheap enough for a few hundred samples on the main thread. */
    fun luma(color: Int): Int {
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        return (r * 299 + g * 587 + b * 114) / 1000
    }

    /**
     * Fraction of neighbouring sample pairs whose luma differs by at least [threshold].
     * This is a proxy for "how much text is in the captured area": text produces many edges,
     * a plain background produces none. Returns 0 for degenerate buffers so callers can keep
     * the base radius instead of guessing.
     */
    fun edgeDensity(
        luma: IntArray,
        width: Int,
        height: Int,
        threshold: Int = EDGE_THRESHOLD
    ): Float {
        if (width < 2 || height < 2 || luma.size < width * height) return 0f
        var edges = 0
        var pairs = 0
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val value = luma[row + x]
                if (x + 1 < width) {
                    pairs++
                    if (kotlin.math.abs(value - luma[row + x + 1]) >= threshold) edges++
                }
                if (y + 1 < height) {
                    pairs++
                    if (kotlin.math.abs(value - luma[(y + 1) * width + x]) >= threshold) edges++
                }
            }
        }
        return if (pairs == 0) 0f else edges.toFloat() / pairs
    }
}
