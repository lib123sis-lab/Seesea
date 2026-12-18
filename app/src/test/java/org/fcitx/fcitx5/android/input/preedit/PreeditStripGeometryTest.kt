/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.preedit

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * G72/G80: the preview row must stay inside the IME window. The row is laid out above the
 * keyboard, so a row taller than the band between the window top (0) and the keyboard top used to
 * paint over the host app. [PreeditStripGeometry] enforces:
 *
 * ```
 * band   = max(keyboardTop, 0)
 * height = min(desiredHeight, band)
 * top    = max(band - height, 0)
 * ```
 *
 * The measure/layout pass itself cannot run on the JVM (`TextView` needs Android), so the
 * on-device matrix in the G77 report covers the visual assertions; these tests pin the arithmetic.
 */
class PreeditStripGeometryTest {

    @Test
    fun shortRowSitsOnTopOfTheKeyboardBand() {
        val bounds = PreeditStripGeometry.fit(desiredHeight = 40, keyboardTop = 300)
        assertEquals(40, bounds.height)
        assertEquals(260, bounds.top)
    }

    @Test
    fun wrappedRowIsCappedToTheKeyboardBand() {
        // The old bug: 3 lines (~120 px) over a 90 px band pushed the row above the window top.
        val bounds = PreeditStripGeometry.fit(desiredHeight = 120, keyboardTop = 90)
        assertEquals(90, bounds.height)
        assertEquals(0, bounds.top)
    }

    @Test
    fun zeroBandCannotShowARowOutsideTheWindow() {
        assertEquals(PreeditRowBounds(0, 0), PreeditStripGeometry.fit(40, 0))
        assertEquals(PreeditRowBounds(0, 0), PreeditStripGeometry.fit(-10, 0))
        assertEquals(PreeditRowBounds(0, 0), PreeditStripGeometry.fit(40, -5))
    }
}
