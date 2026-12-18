/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.preedit

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * P0-2: `BreakIterator.preceding()` returns -1 (DONE) for some inputs; the old code turned that
 * into a 64/128 character delete. These cases pin the safe degradation and the code-point clamp.
 */
class DeleteBeforeCursorPlannerTest {

    @Test
    fun boundaryDoneDegradesToSingleCodePoint() {
        // `BreakIterator.DONE` == -1
        assertEquals(1, DeleteBeforeCursorPlanner.wordDeleteCount("你好世界", -1))
        assertEquals(1, DeleteBeforeCursorPlanner.sentenceDeleteCount("你好世界。再见。", -1))
        assertEquals(1, DeleteBeforeCursorPlanner.wordDeleteCount("hello", -1))
    }

    @Test
    fun pureEmojiDeletesOneCodePointNotHalfTheField() {
        val emoji = "\uD83D\uDE00\uD83D\uDE00\uD83D\uDE00" // three grinning faces
        assertEquals(1, DeleteBeforeCursorPlanner.wordDeleteCount(emoji, -1))

        // A boundary that lands between the two halves of a surrogate pair still counts whole
        // code points: from the high surrogate of the second emoji to the end is two emoji.
        assertEquals(2, DeleteBeforeCursorPlanner.wordDeleteCount(emoji, 2))

        assertEquals(1, DeleteBeforeCursorPlanner.codePointCount("\uD83D\uDE00"))
        assertEquals(3, DeleteBeforeCursorPlanner.codePointCount(emoji))
    }

    @Test
    fun purePunctuationDegradesToSingleCodePoint() {
        assertEquals(1, DeleteBeforeCursorPlanner.wordDeleteCount("，。！？、；：", -1))
        assertEquals(1, DeleteBeforeCursorPlanner.sentenceDeleteCount("……——", -1))
    }

    @Test
    fun wordBoundaryDeletesThePreviousWord() {
        assertEquals(6, DeleteBeforeCursorPlanner.wordDeleteCount("hello world", 5))
        assertEquals(2, DeleteBeforeCursorPlanner.wordDeleteCount("你好世界", 2))
        // boundary at the end means "nothing before it": still one character, never a no-op.
        assertEquals(1, DeleteBeforeCursorPlanner.wordDeleteCount("hello", "hello".length))
    }

    @Test
    fun sentenceBoundaryDeletesThePreviousSentence() {
        val text = "第一句。第二句！"
        assertEquals(4, DeleteBeforeCursorPlanner.sentenceDeleteCount(text, "第一句。".length))
        assertEquals(8, DeleteBeforeCursorPlanner.sentenceDeleteCount(text, 0))
    }

    @Test
    fun countNeverExceedsTextOrWindow() {
        assertEquals(0, DeleteBeforeCursorPlanner.wordDeleteCount("", 0))
        assertEquals(1, DeleteBeforeCursorPlanner.wordDeleteCount("a", 5))
        assertEquals(
            DeleteBeforeCursorPlanner.SENTENCE_WINDOW_CHARS,
            DeleteBeforeCursorPlanner.sentenceDeleteCount("字".repeat(200), 0)
        )
        assertEquals(
            DeleteBeforeCursorPlanner.WORD_WINDOW_CHARS,
            DeleteBeforeCursorPlanner.wordDeleteCount("a".repeat(200), 0)
        )
    }
}
