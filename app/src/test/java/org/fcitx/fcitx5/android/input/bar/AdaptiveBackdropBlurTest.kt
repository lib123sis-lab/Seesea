// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.bar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * D-13: the blur strength must follow the text density hidden behind the keyboard, with stable
 * endpoints and a safe fallback when the captured frame cannot be analysed.
 */
class AdaptiveBackdropBlurTest {

    private val epsilon = 0.0001f

    @Test
    fun emptyBackgroundKeepsTheMinimumRadius() {
        assertEquals(0f, AdaptiveBackdropBlur.strength(0f), epsilon)
        assertEquals(0f, AdaptiveBackdropBlur.strength(AdaptiveBackdropBlur.LOW_DENSITY), epsilon)
        assertEquals(
            AdaptiveBackdropBlur.MIN_RADIUS_DP,
            AdaptiveBackdropBlur.radiusDp(0f),
            epsilon
        )
    }

    @Test
    fun denseTextReachesTheMaximumRadius() {
        assertEquals(1f, AdaptiveBackdropBlur.strength(AdaptiveBackdropBlur.HIGH_DENSITY), epsilon)
        assertEquals(1f, AdaptiveBackdropBlur.strength(0.5f), epsilon)
        assertEquals(
            AdaptiveBackdropBlur.MAX_RADIUS_DP,
            AdaptiveBackdropBlur.radiusDp(0.5f),
            epsilon
        )
    }

    @Test
    fun radiusGrowsMonotonicallyBetweenTheThresholds() {
        val low = AdaptiveBackdropBlur.radiusDp(0.03f)
        val middle = AdaptiveBackdropBlur.radiusDp(0.09f)
        val high = AdaptiveBackdropBlur.radiusDp(0.14f)
        assertTrue("low=$low middle=$middle", low < middle)
        assertTrue("middle=$middle high=$high", middle < high)
        assertTrue(low >= AdaptiveBackdropBlur.MIN_RADIUS_DP)
        assertTrue(high <= AdaptiveBackdropBlur.MAX_RADIUS_DP)
    }

    @Test
    fun unknownDensityFallsBackToTheFixedBaseRadius() {
        val displayDensity = 2.75f
        assertEquals(
            AdaptiveBackdropBlur.BASE_RADIUS_DP * displayDensity,
            AdaptiveBackdropBlur.radiusPx(null, displayDensity),
            epsilon
        )
        assertEquals(
            AdaptiveBackdropBlur.BASE_RADIUS_DP * displayDensity,
            AdaptiveBackdropBlur.radiusPx(Float.NaN, displayDensity),
            epsilon
        )
        assertEquals(0f, AdaptiveBackdropBlur.strength(Float.NaN), epsilon)
    }

    @Test
    fun flatFrameHasNoEdges() {
        val luma = IntArray(24 * 16) { 180 }
        assertEquals(0f, AdaptiveBackdropBlur.edgeDensity(luma, 24, 16), epsilon)
    }

    @Test
    fun singleGlyphIsNotTreatedAsATextWall() {
        val width = 24
        val height = 16
        val luma = IntArray(width * height) { 240 }
        luma[8 * width + 12] = 20
        val density = AdaptiveBackdropBlur.edgeDensity(luma, width, height)
        assertTrue("density=$density", density < AdaptiveBackdropBlur.LOW_DENSITY)
    }

    @Test
    fun alternatingTextRowsAreDense() {
        val width = 24
        val height = 16
        val luma = IntArray(width * height) { index ->
            if ((index / width) % 2 == 0) 20 else 235
        }
        val density = AdaptiveBackdropBlur.edgeDensity(luma, width, height)
        assertTrue("density=$density", density >= AdaptiveBackdropBlur.HIGH_DENSITY)
        assertEquals(1f, AdaptiveBackdropBlur.strength(density), epsilon)
    }

    @Test
    fun degenerateBuffersReportZeroDensity() {
        assertEquals(0f, AdaptiveBackdropBlur.edgeDensity(IntArray(0), 1, 1), epsilon)
        assertEquals(0f, AdaptiveBackdropBlur.edgeDensity(IntArray(4), 2, 4), epsilon)
    }

    @Test
    fun lumaWeightsBrightnessPerChannel() {
        assertEquals(0, AdaptiveBackdropBlur.luma(0xFF000000.toInt()))
        assertEquals(255, AdaptiveBackdropBlur.luma(0xFFFFFFFF.toInt()))
        val green = AdaptiveBackdropBlur.luma(0xFF00FF00.toInt())
        val blue = AdaptiveBackdropBlur.luma(0xFF0000FF.toInt())
        assertTrue("green=$green blue=$blue", green > blue)
    }
}
