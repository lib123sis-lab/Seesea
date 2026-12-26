// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import org.junit.Assert.*
import org.junit.Test

class KeyPreviewTextTest {
    @Test fun emptyPreviewHasNoActionsOrSharedContent() {
        KeyPreviewText().insert("other preview")
        with(KeyPreviewText()) {
            assertFalse(insert(""))
            assertFalse(selectAll())
            assertFalse(undo())
            assertFalse(clear())
            assertFalse(backspace())
            assertFalse(move(-1))
            assertFalse(move(1))
            assertEquals("", text)
            assertEquals(0, caret)
            assertFalse(selected)
        }
    }

    @Test fun insertInMiddleUndoesOnlyTheLastCommitAndRestoresCaret() {
        with(KeyPreviewText()) {
            assertTrue(insert("甲乙"))
            assertTrue(move(-1))
            assertTrue(insert(" hello\n😀"))
            assertEquals("甲 hello\n😀乙", text)
            assertEquals("甲 hello\n😀".length, caret)
            assertTrue(undo())
            assertEquals("甲乙", text)
            assertEquals(1, caret)
            assertFalse(undo())
        }
    }

    @Test fun replacementRestoresSelectionAndArrowsCollapseItToEitherEdge() {
        with(KeyPreviewText()) {
            assertTrue(insert("原文"))
            assertTrue(selectAll())
            assertFalse(selectAll())
            assertFalse(move(0))
            assertTrue(insert("替换"))
            assertFalse(selected)
            assertEquals("替换", text)
            assertTrue(undo())
            assertTrue(selected)
            assertEquals("原文", text)
            assertTrue(move(-1))
            assertFalse(selected)
            assertEquals(0, caret)
            assertFalse(backspace())
            assertTrue(selectAll())
            assertTrue(move(1))
            assertFalse(selected)
            assertEquals(text.length, caret)
        }
    }

    @Test fun clearAndBackspaceDiscardStaleUndo() {
        with(KeyPreviewText()) {
            insert("甲")
            insert("乙丙")
            assertTrue(backspace())
            assertEquals("甲乙", text)
            assertFalse(undo())
            insert("丁")
            selectAll()
            assertTrue(backspace())
            assertEquals("", text)
            assertFalse(selected)
            assertFalse(undo())
            insert("再试")
            assertTrue(clear())
            assertEquals(0, caret)
            assertFalse(undo())
        }
    }

    @Test fun moveAndDeleteKeepWholeVisibleCharacters() {
        for (cluster in listOf("𠮷", "👨‍👩‍👧", "👩🏽‍💻", "🇨🇳", "e\u0301", "1️⃣")) {
            with(KeyPreviewText()) {
                insert("甲${cluster}乙")
                assertTrue(move(-2))
                assertEquals(cluster, 1, caret)
                assertTrue(move(1))
                assertEquals(cluster, 1 + cluster.length, caret)
                assertTrue(backspace())
                assertEquals("甲乙", text)
                assertEquals(1, caret)
                assertTrue(move(Int.MIN_VALUE))
                assertEquals(0, caret)
                assertTrue(move(Int.MAX_VALUE))
                assertEquals(text.length, caret)
            }
        }
    }

    @Test fun editingBetweenEmojiCannotStrandCaretInsideNewCluster() {
        with(KeyPreviewText()) {
            insert("👩💻")
            move(-1)
            insert("\u200D")
            assertEquals("👩‍💻", text)
            assertEquals(text.length, caret)
            assertTrue(backspace())
            assertEquals("", text)
            insert("🇨x🇳")
            move(-1)
            assertTrue(backspace())
            assertEquals("🇨🇳", text)
            assertEquals(text.length, caret)
        }
    }

    @Test fun longBindingCanBeInsertedEditedAndUndoneWithoutLosingTheEnd() {
        with(KeyPreviewText()) {
            val phrase = "原文\n👩🏽‍💻".repeat(750)
            assertTrue(insert("甲乙"))
            assertTrue(move(-1))
            assertTrue(insert(phrase))
            assertEquals("甲${phrase}乙", text)
            assertEquals(1 + phrase.length, caret)
            assertTrue(undo())
            assertEquals("甲乙", text)
            assertEquals(1, caret)
            assertTrue(insert(phrase))
            assertTrue(backspace())
            assertEquals("甲" + phrase.removeSuffix("👩🏽‍💻") + "乙", text)
        }
    }

    @Test fun oversizedPasteIsAtomicAndDoesNotConsumeUndoOrSelection() {
        with(KeyPreviewText()) {
            val entire = "😀".repeat(32768)
            assertTrue(insert(entire))
            assertFalse(insert("x"))
            assertEquals(entire, text)
            assertTrue(undo())
            assertEquals("", text)
            assertTrue(insert(entire))
            assertTrue(selectAll())
            assertFalse(insert(entire + "x"))
            assertTrue(selected)
            assertTrue(insert("ok"))
            assertTrue(undo())
            assertEquals(entire, text)
            assertTrue(selected)
            assertFalse(undo())
        }
    }
}
