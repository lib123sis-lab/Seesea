/*
 * Copyright (C) 2026 Fcitx5 for Android Contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */

package org.fcitx.fcitx5.android.input.preedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreeditSegmentEditorTest {

    /** A small syllable table: enough to exercise segmentation without the real dictionary. */
    private val readings = setOf(
        "ni", "hao", "zhong", "guo", "a", "o", "e", "wo", "shi", "de", "ling", "tiao",
    )

    private val reading: (String) -> Boolean = { it in readings }

    private fun spans(preedit: String) = PreeditSegmentEditor.split(preedit, reading)
        .map { preedit.substring(it.first, it.last + 1) }

    @Test
    fun splitsACompoundIntoItsSyllables() {
        assertEquals(listOf("ni", "hao"), spans("nihao"))
        assertEquals(listOf("zhong", "guo"), spans("zhongguo"))
        assertEquals(listOf("wo", "shi", "de"), spans("woshide"))
    }

    @Test
    fun keepsNonLettersInTheirOwnSpans() {
        assertEquals(listOf("ni", "1", "hao"), spans("ni1hao"))
        assertEquals(listOf("a", "!", "o"), spans("a!o"))
    }

    @Test
    fun unknownLetterRunsFallBackToPerCharacterSpans() {
        // "zzz" is not a syllable, so every letter has to stand alone instead of failing outright.
        assertEquals(listOf("z", "z", "z"), spans("zzz"))
        assertEquals(emptyList<String>(), spans(""))
    }

    @Test
    fun focusFollowsTheCaret() {
        val segments = PreeditSegmentEditor.split("nihao", reading)
        assertEquals(0, PreeditSegmentEditor.focusedIndex(segments, caret = 2))
        assertEquals(1, PreeditSegmentEditor.focusedIndex(segments, caret = 5))
        // A caret at the very start still resolves to the first segment.
        assertEquals(0, PreeditSegmentEditor.focusedIndex(segments, caret = 0))
        assertEquals(-1, PreeditSegmentEditor.focusedIndex(emptyList(), caret = 3))
    }

    @Test
    fun replacingOnlyTouchesTheFocusedSegment() {
        val preedit = "nihao"
        val segments = PreeditSegmentEditor.split(preedit, reading)
        val replaced = PreeditSegmentEditor.replace(preedit, segments, index = 0, inserted = "mi")
        assertNotNull(replaced)
        assertEquals("mihao", replaced!!.preedit)
        assertEquals(2, replaced.caret)
        assertEquals("ni", replaced.replaced)
        assertEquals("mi", replaced.inserted)

        val tail = PreeditSegmentEditor.replace(preedit, segments, index = 1, inserted = "hao")
        assertEquals("nihao", tail!!.preedit)
    }

    @Test
    fun illegalOrOutOfRangeEditsAreRejected() {
        val segments = PreeditSegmentEditor.split("nihao", reading)
        assertNull(PreeditSegmentEditor.replace("nihao", segments, index = 5, inserted = "mi"))
        assertNull(PreeditSegmentEditor.replace("nihao", segments, index = 0, inserted = ""))
        assertNull(PreeditSegmentEditor.replace("nihao", segments, index = 0, inserted = "米"))
    }

    @Test
    fun aStaleCallbackIsRejectedAfterNewInput() {
        val session = PreeditSegmentEditor.Session()
        val request = session.bump()
        assertTrue(session.isCurrent(request))
        val newer = session.bump()
        assertTrue(!session.isCurrent(request))
        assertTrue(session.isCurrent(newer))
    }
}
