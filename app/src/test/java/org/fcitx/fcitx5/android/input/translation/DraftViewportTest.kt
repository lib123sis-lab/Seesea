// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import org.junit.Assert.assertEquals
import org.junit.Test

class DraftViewportTest {
    @Test fun glassPillReservesOnlyItsOwnHeightAndGap() {
        assertEquals(0, DraftViewport.deckOffset(false, 48, 84, 8))
        assertEquals(0, DraftViewport.deckOffset(true, null, 84, 8))
        assertEquals(92, DraftViewport.deckOffset(true, 48, 84, 8))
        assertEquals(108, DraftViewport.deckOffset(true, 100, 84, 8))
        assertEquals(180, DraftViewport.deckOffset(true, 172, 84, 8))
    }

    private fun height(lines: Int, expanded: Boolean = false, size: Int = 22) =
        DraftViewport.height(lines, expanded, size, 48, 24)

    @Test fun automaticGrowthStopsAtTwoLines() {
        assertEquals(48, height(0))
        assertEquals(48, height(1))
        assertEquals(72, height(2))
        assertEquals(72, height(500))
    }

    @Test fun manualExpansionTracksShorteningAndRespectsFontScale() {
        assertEquals(120, height(5, true))
        assertEquals(96, height(3, true))
        assertEquals(48, height(1, true))
        assertEquals(92, height(3, size = 40))
    }
}
