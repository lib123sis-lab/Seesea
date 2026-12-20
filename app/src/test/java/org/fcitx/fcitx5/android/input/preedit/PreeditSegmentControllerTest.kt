package org.fcitx.fcitx5.android.input.preedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreeditSegmentControllerTest {
    @Test fun gridStartsOnFirstReadingAndResetsOnReopen() {
        val c = controller()
        c.updateGrid("nihao")
        assertEquals(0, c.focusedIndex)
        assertTrue(c.select(1))
        c.updateGrid("nihao")
        assertEquals(1, c.focusedIndex)
        c.updateGrid("")
        c.updateGrid("nihao")
        assertEquals(0, c.focusedIndex)
    }

    private val syllables = setOf("ni", "hao", "wo", "shi", "zhong", "guo")
    private fun controller() = PreeditSegmentController { text ->
        PreeditSegmentEditor.split(text) { it in syllables }
    }

    @Test
    fun splitsMultiSyllablePreeditAndFocusFollowsCaret() {
        val c = controller()
        c.update("nihao")
        assertEquals(2, c.segments.size)
        assertEquals(1, c.focusedIndex)

        // The focus follows the caret when the composition itself changes; an unchanged
        // re-publication keeps the focus (see samePreeditKeepsSelectedFocus).
        val shifted = controller()
        shifted.update("nihao", caret = 2)
        assertEquals(0, shifted.focusedIndex)
    }

    @Test
    fun selectReturnsFalseForOutOfRange() {
        val c = controller()
        c.update("nihao")
        assertFalse(c.select(-1))
        assertFalse(c.select(5))
        assertTrue(c.select(0))
        assertEquals(0, c.focusedIndex)
    }

    @Test
    fun replaceFocusedOnlyTouchesFocusedSegment() {
        val c = controller()
        c.update("nihao", caret = 2)
        assertEquals("mhao", c.replaceFocused('m'))
        assertEquals("mhao", c.current())
    }

    @Test
    fun replaceFocusedRejectsNonAscii() {
        val c = controller()
        c.update("nihao")
        assertNull(c.replaceFocused('1'))
        assertEquals("nihao", c.current())
    }

    @Test
    fun emptyPreeditHasNoFocus() {
        val c = controller()
        c.update("")
        assertEquals(-1, c.focusedIndex)
        assertTrue(c.segments.isEmpty())
    }

    @Test
    fun samePreeditKeepsSelectedFocus() {
        val c = controller()
        c.update("nihao")
        assertEquals(1, c.focusedIndex)
        assertTrue(c.select(0))
        c.update("nihao")
        assertEquals(0, c.focusedIndex)
    }
}
