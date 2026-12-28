// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import org.fcitx.fcitx5.android.input.EditorDeletion.Backspace
import org.junit.Assert.assertEquals
import org.junit.Test

class EditorDeletionTest {
    @Test fun directDeletionRequiresOptInAndACaretOrSelection() {
        assertEquals(Backspace.KEY_EVENT, EditorDeletion.backspace(false, true, 8))
        assertEquals(Backspace.KEY_EVENT, EditorDeletion.backspace(true, false, 0))
        assertEquals(Backspace.KEY_EVENT, EditorDeletion.backspace(true, false, -1))
        assertEquals(Backspace.SELECTION, EditorDeletion.backspace(true, true, 0))
        assertEquals(Backspace.CODE_POINT, EditorDeletion.backspace(true, false, 8))
    }

    @Test fun boundedReadsDistinguishHiddenAndEmptyTextAndCountSurrogatePairsOnce() {
        assertEquals(0, EditorDeletion.boundedCount(0) { error("unexpected read") })
        assertEquals(5, EditorDeletion.boundedCount(5) { null })
        assertEquals(0, EditorDeletion.boundedCount(5) { "" })
        assertEquals(2, EditorDeletion.boundedCount(4) { assertEquals(8, it); "你😀" })
        assertEquals(1, EditorDeletion.boundedCount(Int.MAX_VALUE) { assertEquals(4096, it); "😀" })
    }

    @Test fun spansRespectWordAndSentenceBoundaries() {
        assertEquals(0, EditorDeletion.Span.WORD.count(""))
        assertEquals(5, EditorDeletion.Span.WORD.count("hello world"))
        assertEquals(4, EditorDeletion.Span.SENTENCE.count("第一句。再见了。"))
    }
}
