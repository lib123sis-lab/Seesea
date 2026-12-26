// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.junit.Assert.*
import org.junit.Test

class KeyboardSizingTest {
    private fun measure(
        w: Int = 400, h: Int = 800, percent: Int = 35, font: Float = 1f,
        tier: Float = 1f, ratio: Float = 1f, width: Int = w, height: Int = h,
        floating: Boolean = false
    ) = KeyboardSizing.measure(
        w, h, 1f, w, h, width, height, font, tier, percent, 32, 24, ratio, floating
    )

    @Test fun defaultKeepsPercentWhileTiersRespectPortraitWidthAndLandscapeHeight() {
        assertEquals(280, measure().size.keyboardHeightPx)
        assertEquals(168, measure(tier = .9f).size.keyboardHeightPx)
        assertEquals(208, measure(tier = 1.1f).size.keyboardHeightPx)
        assertEquals(140, measure(w = 800, h = 400, tier = .9f).size.keyboardHeightPx)
        assertEquals(352, measure(font = 2f).size.keyboardHeightPx)
    }

    @Test fun liveDragUsesUnscaledBaselineAndNeverEnlargesTheFloatingProfile() {
        val dragged = measure(ratio = 1.2f)
        assertEquals(280, dragged.baselinePx)
        assertEquals(336, dragged.size.keyboardHeightPx)
        assertEquals(496, measure(percent = 60, ratio = 1.3f).size.keyboardHeightPx)
        val tablet = measure(1200, 900, width = 480, floating = true, ratio = 1.3f)
        assertEquals(tablet.baselinePx, tablet.size.keyboardHeightPx)
        assertEquals(0, tablet.size.bottomPaddingPx)
        assertTrue(tablet.size.compact)
    }

    @Test fun splitWindowRetainsItsOwnLimitsAndNeverBecomesTheWholeDisplay() {
        val short = measure(1200, 900, width = 350, height = 190)
        assertTrue(short.size.tiny)
        assertTrue(short.size.keyboardHeightPx <= 190)
        assertEquals(0, short.size.bottomPaddingPx)
        assertTrue(short.size.sidePaddingPx <= 11)
        val half = measure(1200, 900, width = 480)
        assertTrue(half.size.compact)
        assertEquals(28, half.size.sidePaddingPx)
    }
}
