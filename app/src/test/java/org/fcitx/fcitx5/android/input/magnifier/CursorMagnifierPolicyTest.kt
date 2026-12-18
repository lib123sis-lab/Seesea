/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.magnifier

import org.fcitx.fcitx5.android.input.magnifier.CursorMagnifier.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G38: what the loupe magnifies. Numbers are keyboard-local px, 200px loupe, keyboard spanning
 * y[1000,1800], so the placement lift is 150.
 */
class CursorMagnifierPolicyTest {

    private val diameter = 200
    private val anchor = Rect(100, 1400, 900, 1500)

    private fun snapshot(
        text: String,
        caret: Int,
        kbTop: Int = 1000,
        kbHeight: Int = 800,
        capacity: Int = CursorMagnifierPolicy.DEFAULT_VISIBLE_CHARS,
    ) = CursorMagnifierPolicy.Snapshot(
        composingText = text,
        caretIndex = caret,
        anchor = anchor,
        loupeDiameterPx = diameter,
        keyboardTop = kbTop,
        keyboardHeight = kbHeight,
        visibleChars = capacity,
    )

    @Test
    fun hiddenWhenTheGestureDidNotAskForIt() {
        val r = CursorMagnifierPolicy.resolve(snapshot("zhongguo", 3), show = false)
        assertFalse(r.visible)
        assertEquals("", r.windowText)
    }

    @Test
    fun hiddenWhenThereIsNoComposition() {
        // English is composed by the IME, but a committed field has nothing to magnify; the loupe
        // must never paint an empty bubble or fall back to inventing text.
        val r = CursorMagnifierPolicy.resolve(snapshot("", 0), show = true)
        assertFalse(r.visible)
        assertEquals("", r.windowText)
    }

    @Test
    fun windowKeepsTheCaretCentered() {
        val r = CursorMagnifierPolicy.resolve(snapshot("0123456789abcdef", 8), show = true)
        assertTrue(r.visible)
        assertEquals("3456789abc", r.windowText)
        assertEquals(5, r.caretInWindow)
    }

    @Test
    fun caretAtStartPinsTheWindowToTheStart() {
        val r = CursorMagnifierPolicy.resolve(snapshot("0123456789abcdef", 0), show = true)
        assertEquals("0123456789", r.windowText)
        assertEquals(0, r.caretInWindow)
    }

    @Test
    fun caretAtEndPinsTheWindowToTheEnd() {
        val r = CursorMagnifierPolicy.resolve(snapshot("0123456789abcdef", 16), show = true)
        assertEquals("6789abcdef", r.windowText)
        assertEquals(10, r.caretInWindow)
    }

    @Test
    fun shortCompositionIsShownWhole() {
        val r = CursorMagnifierPolicy.resolve(snapshot("你好", 1), show = true)
        assertTrue(r.visible)
        assertEquals("你好", r.windowText)
        assertEquals(1, r.caretInWindow)
    }

    @Test
    fun staleCaretIndexIsClampedInsteadOfCrashing() {
        // Host clients report cursor positions in their own text; a lagging index must not throw.
        val r = CursorMagnifierPolicy.resolve(snapshot("abcdef", 99), show = true)
        assertEquals("abcdef", r.windowText)
        assertEquals(6, r.caretInWindow)
    }

    @Test
    fun placementUsesTheStripBottomAsTheCaretLine() {
        val r = CursorMagnifierPolicy.resolve(snapshot("lüshi", 2), show = true)
        assertTrue(r.geometry.visible)
        assertEquals(1500 - 150, r.geometry.anchorCenterY)
        assertEquals(diameter, r.geometry.loupeDiameterPx)
        // caret x is derived from the caret index inside the strip, not from the finger.
        assertEquals(100 + 800 * 2 / 5, r.geometry.caretOffsetPx + 100)
    }

    @Test
    fun keyboardTooShortToHoldTheLoupeHidesIt() {
        val r = CursorMagnifierPolicy.resolve(
            snapshot("zhongguo", 3, kbTop = 1000, kbHeight = 100),
            show = true,
        )
        assertFalse(r.visible)
    }

    @Test
    fun caretLineNeverEscapesTheWindow() {
        for (caret in 0..16) {
            val r = CursorMagnifierPolicy.resolve(snapshot("0123456789abcdef", caret), show = true)
            assertTrue(r.visible)
            assertTrue(r.caretInWindow in 0..r.windowText.length)
        }
    }
}
