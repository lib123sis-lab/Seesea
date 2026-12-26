// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyPreviewSizingTest {
    private fun fit(
        width: Int = 380, display: Int = 400, height: Int = 240, rows: Int = 4,
        side: Int = 20, bottom: Int = 0, lift: Int = 80, density: Float = 1f
    ) = KeyPreviewSizing(width, display, density, height, rows, side, bottom, lift)

    @Test fun tallKeyboardAndLiftDoNotEnlargeThePreviewOrItsShortcuts() {
        val phone = fit(height = 600)
        assertEquals(192, phone.keysHeightPx)
        assertEquals(19, phone.sidePaddingPx)
        assertEquals(48, phone.liftHeightPx)
        assertEquals(23, phone.liftIconHeightPx(24))
        assertEquals(24, fit(width = 400).liftIconHeightPx(24))
        assertEquals(16, fit(width = 400).liftIconHeightPx(16))
    }

    @Test fun smallestVisibleLiftUsesTheLiveThreeDpInsetsButKeepsTheFullTarget() {
        val short = fit(width = 400, lift = 28)
        assertEquals(22, short.liftIconHeightPx(24))
        assertEquals(36, short.liftHeightPx)
        assertEquals(24, fit(lift = 0).liftHeightPx)
        assertEquals(30, fit(width = 400, lift = 0, bottom = 30).liftHeightPx)
    }

    @Test fun tabletUsesThePaneWidthAndScalesSavedPaddingAndIntrinsicIconTogether() {
        val pane = fit(width = 1200, display = 2400, density = 2f, height = 660, side = 88, lift = 80)
        assertEquals(330, pane.keysHeightPx)
        assertEquals(44, pane.sidePaddingPx)
        assertEquals(80, pane.liftHeightPx)
        assertEquals(24, pane.liftIconHeightPx(48))
    }

    @Test fun narrowAndExtraRowLayoutsProtectUsableKeysEvenWithExtremePadding() {
        for (rows in 4..5) {
            val pane = fit(width = 220, display = 1040, height = 260, rows = rows, side = 300)
            assertEquals(36 * rows, pane.keysHeightPx)
            assertTrue(220 - 2 * pane.sidePaddingPx >= 200)
        }
        assertEquals(0, fit(width = 160, side = 300).sidePaddingPx)
        assertEquals(160, fit(width = 400, height = 160).keysHeightPx)
    }

    @Test fun aPartialLastSymbolsPageDoesNotStretchEachKeyToFillTheDeck() {
        assertEquals(96, fit(height = 600, rows = 2).keysHeightPx)
    }
}
