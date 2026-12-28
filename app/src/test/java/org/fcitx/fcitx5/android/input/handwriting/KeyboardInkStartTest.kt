// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardInkStartTest {
    @Test fun commonFingerDriftIsNotInkAcrossDensities() {
        for (density in listOf(1f, 2f, 3f, 4f)) {
            val gate = KeyboardInkStart()
            val slop = (8 * density).toInt()
            gate.begin(0)
            assertFalse(gate.ready(11 * density, 7 * density, 60, density, slop))
            assertFalse(gate.ready(17 * density, 0f, 16, density, slop))
            assertTrue(gate.ready(17 * density, 0f, 40, density, slop))
            assertTrue(gate.ready(25 * density, 0f, 16, density, slop))
            assertFalse(gate.ready(25 * density, 0f, 280, density, slop))
        }
    }

    @Test fun rapidAlternationStaysOnKeysButIntentionalLongStrokesNeedNoPause() {
        val gate = KeyboardInkStart()
        gate.begin(20)
        for (n in 1..30) {
            gate.finish(n * 100L)
            gate.begin(n * 100L + 23)
            assertFalse(gate.ready(24f, -13f, 64, 1f, 8))
            assertFalse(gate.ready(35f, 5f, 25, 1f, 8))
            assertTrue(gate.ready(-46f, 1f, 25, 1f, 8))
            assertTrue(gate.ready(-25f, 25f, 61, 1f, 8))
        }
        gate.finish(3100)
        gate.begin(3251)
        assertTrue(gate.ready(18f, 0f, 60, 1f, 8))
    }

    @Test fun resetDropsThePreviousEditorsCadenceAndPendingContact() {
        val gate = KeyboardInkStart()
        gate.begin(0)
        gate.finish(100)
        gate.begin(101)
        gate.reset()
        assertFalse(gate.ready(80f, 5f, 50, 1f, 8))
        gate.begin(110)
        assertTrue(gate.ready(18f, 0f, 50, 1f, 8))
        assertFalse(gate.ready(18f, 0f, 50, 1f, 16))
    }
}
