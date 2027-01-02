// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.clipboard

import org.junit.Assert.assertEquals
import org.junit.Test

class ClipboardGridTest {
    @Test fun imageOccupiesTwoDecoratedRowsIncludingFractionalDensity() {
        for ((row, gap) in listOf(44 to 8, 88 to 16, 116 to 22, 127 to 24)) {
            val image = ClipboardGrid.imageHeight(row, gap)
            assertEquals(2 * (row + gap), image + gap)
            assertEquals(row, ClipboardGrid.textHeight(row, row, gap))
            assertEquals(image, ClipboardGrid.textHeight(row + 1, row, gap))
            assertEquals(image, ClipboardGrid.textHeight(image, row, gap))
            assertEquals(image + gap + row, ClipboardGrid.textHeight(image + 1, row, gap))
        }
    }
}
