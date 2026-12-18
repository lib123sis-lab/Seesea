/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.magnifier

import org.fcitx.fcitx5.android.input.magnifier.CursorMagnifier.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G38: keyboard-local loupe placement. Numbers are keyboard-local px with a 200px loupe, so the
 * lift is 150 (0.75 × diameter) and the half-size is 100.
 */
class CursorMagnifierTest {

    private val diameter = 200
    private val keyboardTop = 1000
    private val keyboardHeight = 800 // keyboard occupies y in [1000, 1800]

    private fun geometry(
        anchor: Rect,
        caretX: Int,
        caretY: Int,
        d: Int = diameter,
        top: Int = keyboardTop,
        height: Int = keyboardHeight,
    ) = CursorMagnifier.geometry(anchor, caretX, caretY, d, top, height)

    @Test
    fun centeredAboveCaretWithRoom() {
        // Mid-keyboard anchor: the loupe fits above the caret, nothing flips.
        val g = geometry(Rect(100, 1400, 900, 1500), caretX = 500, caretY = 1450)
        assertTrue(g.visible)
        assertEquals(200, g.loupeDiameterPx)
        assertEquals(500, g.anchorCenterX)
        assertEquals(1300, g.anchorCenterY) // 1450 - 150
        assertEquals(400, g.caretOffsetPx)
    }

    @Test
    fun clampsToLeftEdgeOfAnchor() {
        val g = geometry(Rect(100, 1400, 900, 1500), caretX = 60, caretY = 1450)
        assertTrue(g.visible)
        // 100 (left) + 8 (margin) + 100 (radius)
        assertEquals(208, g.anchorCenterX)
        assertEquals(0, g.caretOffsetPx)
    }

    @Test
    fun clampsToRightEdgeOfAnchor() {
        val g = geometry(Rect(100, 1400, 900, 1500), caretX = 980, caretY = 1450)
        assertTrue(g.visible)
        // 900 (right) - 8 (margin) - 100 (radius)
        assertEquals(792, g.anchorCenterX)
        assertEquals(800, g.caretOffsetPx)
    }

    @Test
    fun flipsBelowWhenTopEdgeWouldBeCrossed() {
        // Caret in a preview row just under the keyboard's top edge: no room above.
        val g = geometry(Rect(0, 1000, 1080, 1060), caretX = 540, caretY = 1020)
        assertTrue(g.visible)
        assertEquals(540, g.anchorCenterX)
        assertEquals(1170, g.anchorCenterY) // 1020 + 150
    }

    @Test
    fun prefersAboveEvenWhenBelowWouldAlsoFit() {
        val g = geometry(Rect(0, 400, 1080, 500), caretX = 540, caretY = 1000, top = 0, height = 2000)
        assertTrue(g.visible)
        assertEquals(850, g.anchorCenterY) // above wins by default
    }

    @Test
    fun hidesWhenKeyboardIsNotShown() {
        val g = geometry(Rect(0, 0, 1080, 60), caretX = 100, caretY = 30, top = 1000, height = 0)
        assertFalse(g.visible)
    }

    @Test
    fun hidesWhenKeyboardIsTooShortForEitherSide() {
        // 150px of keyboard cannot hold a 200px loupe above or below the caret.
        val g = geometry(Rect(0, 1000, 1080, 1060), caretX = 540, caretY = 1070, height = 150)
        assertFalse(g.visible)
    }

    @Test
    fun hidesForEmptyAnchor() {
        assertFalse(geometry(Rect(0, 0, 0, 0), caretX = 0, caretY = 0).visible)
        assertFalse(geometry(Rect(100, 1400, 100, 1500), caretX = 100, caretY = 1450).visible)
        assertFalse(geometry(Rect(100, 1400, 900, 1400), caretX = 500, caretY = 1400).visible)
    }

    @Test
    fun hidesForNonPositiveDiameter() {
        assertFalse(geometry(Rect(0, 1400, 1080, 1500), caretX = 540, caretY = 1450, d = 0).visible)
    }

    @Test
    fun narrowAnchorFallsBackToAnchorCenter() {
        // Anchor is 80px wide, the loupe 200px: the margins invert, so center it.
        val g = geometry(Rect(100, 1400, 180, 1500), caretX = 170, caretY = 1450)
        assertTrue(g.visible)
        assertEquals(140, g.anchorCenterX) // 100 + 80 / 2
        assertEquals(70, g.caretOffsetPx)
    }

    @Test
    fun caretOffsetIsClampedAtBothEnds() {
        val before = geometry(Rect(100, 1400, 900, 1500), caretX = -50, caretY = 1450)
        assertEquals(0, before.caretOffsetPx)
        val after = geometry(Rect(100, 1400, 900, 1500), caretX = 5000, caretY = 1450)
        assertEquals(800, after.caretOffsetPx)
    }

    @Test
    fun visibleLoupeNeverLeavesTheKeyboard() {
        val anchor = Rect(0, 1000, 1080, 1060)
        for (caretY in 1000..1800 step 25) {
            val g = geometry(anchor, caretX = 540, caretY = caretY)
            if (!g.visible) continue
            val top = g.anchorCenterY - g.loupeDiameterPx / 2
            val bottom = g.anchorCenterY + g.loupeDiameterPx / 2
            assertTrue("top $top above keyboard for caretY=$caretY", top >= keyboardTop)
            assertTrue("bottom $bottom below keyboard for caretY=$caretY", bottom <= keyboardTop + keyboardHeight)
        }
    }

    @Test
    fun caretAdvanceCoversFirstAndLastCharacter() {
        assertEquals(0, CursorMagnifier.caretAdvancePx(textWidthPx = 300, cursorIndex = 0, length = 3))
        assertEquals(300, CursorMagnifier.caretAdvancePx(textWidthPx = 300, cursorIndex = 3, length = 3))
    }

    @Test
    fun caretAdvanceCoversMiddleCharacter() {
        assertEquals(100, CursorMagnifier.caretAdvancePx(300, 1, 3))
        assertEquals(200, CursorMagnifier.caretAdvancePx(300, 2, 3))
    }

    @Test
    fun caretAdvanceRoundsHalfUp() {
        // 33.3 and 66.7 px respectively.
        assertEquals(33, CursorMagnifier.caretAdvancePx(100, 1, 3))
        assertEquals(67, CursorMagnifier.caretAdvancePx(100, 2, 3))
    }

    @Test
    fun caretAdvanceClampsOutOfRangeIndices() {
        assertEquals(0, CursorMagnifier.caretAdvancePx(300, -4, 3))
        assertEquals(300, CursorMagnifier.caretAdvancePx(300, 99, 3))
    }

    @Test
    fun caretAdvanceHandlesDegenerateRuns() {
        assertEquals(0, CursorMagnifier.caretAdvancePx(300, 2, 0))
        assertEquals(0, CursorMagnifier.caretAdvancePx(0, 2, 3))
        assertEquals(0, CursorMagnifier.caretAdvancePx(-10, 2, 3))
    }
}
