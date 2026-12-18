/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardHeightPolicyTest {

    private val widths = intArrayOf(320, 411, 600)

    @Test
    fun threeTiersAreOrderedAndStayInsideTheWidthBand() {
        for (width in widths) {
            val compact = KeyboardHeightPolicy.heightDp(width, KeyboardHeightPolicy.SCALE_COMPACT)
            val standard = KeyboardHeightPolicy.heightDp(width, KeyboardHeightPolicy.SCALE_DEFAULT)
            val roomy = KeyboardHeightPolicy.heightDp(width, KeyboardHeightPolicy.SCALE_ROOMY)

            assertTrue("tiers must grow with scale at $width", compact < standard)
            assertTrue("tiers must grow with scale at $width", standard < roomy)
            for (height in intArrayOf(compact, standard, roomy)) {
                assertTrue(
                    "$height dp is outside the 42%..52% band of $width dp",
                    height >= width * 42 / 100 && height <= (width * 52 + 99) / 100
                )
            }
        }
    }

    @Test
    fun defaultTierIsFortySevenPercentOfTheScreenWidth() {
        assertEquals(150, KeyboardHeightPolicy.heightDp(320, 1.0f))
        assertEquals(193, KeyboardHeightPolicy.heightDp(411, 1.0f))
        assertEquals(282, KeyboardHeightPolicy.heightDp(600, 1.0f))
    }

    @Test
    fun tinyScaleIsClampedToTheLowerBound() {
        assertEquals(173, KeyboardHeightPolicy.heightDp(411, 0.1f))
        assertEquals(134, KeyboardHeightPolicy.heightDp(320, 0.1f))
        assertEquals(252, KeyboardHeightPolicy.heightDp(600, 0.1f))
    }

    @Test
    fun largeScaleIsClampedToTheUpperBound() {
        assertEquals(214, KeyboardHeightPolicy.heightDp(411, 10.0f))
        assertEquals(166, KeyboardHeightPolicy.heightDp(320, 10.0f))
        assertEquals(312, KeyboardHeightPolicy.heightDp(600, 10.0f))
    }

    @Test
    fun compactAndRoomyTiersMatchTheExpectedPixels() {
        // 0.9 * 47% = 42.3%, 1.1 * 47% = 51.7% before the band clamp.
        assertEquals(135, KeyboardHeightPolicy.heightDp(320, KeyboardHeightPolicy.SCALE_COMPACT))
        assertEquals(174, KeyboardHeightPolicy.heightDp(411, KeyboardHeightPolicy.SCALE_COMPACT))
        assertEquals(254, KeyboardHeightPolicy.heightDp(600, KeyboardHeightPolicy.SCALE_COMPACT))

        assertEquals(165, KeyboardHeightPolicy.heightDp(320, KeyboardHeightPolicy.SCALE_ROOMY))
        assertEquals(212, KeyboardHeightPolicy.heightDp(411, KeyboardHeightPolicy.SCALE_ROOMY))
        assertEquals(310, KeyboardHeightPolicy.heightDp(600, KeyboardHeightPolicy.SCALE_ROOMY))
    }
}
