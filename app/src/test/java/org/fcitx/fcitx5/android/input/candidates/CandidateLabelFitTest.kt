// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.*
import org.junit.Test

class CandidateLabelFitTest {
    @Test fun tallSingleLineKeepsLowAndHighInkInsideTheAvailableRow() {
        // The baseline and low punctuation can both lie below a fixed-height row.
        val fit = candidateLineScale(lines = 1, lineHeight = 87, room = 56)
        assertEquals(56f / 87, fit, .0001f)
        assertTrue((70 - 15) * fit >= 0f)
        assertTrue((70 + 7) * fit < 56f)
        assertEquals(1f, candidateLineScale(1, 56, 56), 0f)
        assertEquals(1f, candidateLineScale(1, 32, 56), 0f)
        assertEquals(1f, candidateLineScale(2, 80, 56), 0f)
        assertEquals(1f, candidateLineScale(1, 80, 0), 0f)
        assertEquals(1f, candidateLineScale(1, 0, 56), 0f)
    }

    @Test fun shortLabelsIncludeFullWidthPunctuationAndSupplementaryCharacters() {
        for (text in listOf("，", "，。", "行程", "𠮷野", "𠮷𠮷𠮷𠮷", "🙂", "e\u0301"))
            assertTrue(shortCandidate(text))
        assertFalse(shortCandidate(""))
        assertFalse(shortCandidate("候选需要完整显示"))
    }

    @Test fun onlyAnEllipsisThatHidesTheWholeLabelNeedsAGlyph() {
        assertNull(candidateGlyphIfHidden("春天到了", 0, 0))
        assertNull(candidateGlyphIfHidden("春天到了", 1, 3))
        assertEquals("春", candidateGlyphIfHidden(" 春天到了", 0, 5))
        for (glyph in listOf("𠮷", "👨‍👩‍👧", "🇩🇪", "👋🏾", "e\u0301", "，"))
            assertEquals(glyph, candidateGlyphIfHidden(glyph + "后面", 0, glyph.length + 2))
    }
}
