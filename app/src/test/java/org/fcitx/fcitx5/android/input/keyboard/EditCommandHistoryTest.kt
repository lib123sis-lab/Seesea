// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.input.EditorCommitHistory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EditCommandHistoryTest {
    @Test fun pasteUndoMatchesExactUtf16TextIncludingWhitespaceAndEmoji() {
        val history = EditorCommitHistory()
        val pasted = "  Example中\n\uD83D\uDE80 "
        history.recordPaste(pasted, 8, allowed = true)
        history.recordPaste(" ", 8 + pasted.length, allowed = true)
        val editor = "existing$pasted "
        assertEquals(" ", history.popMatching(editor.length) { editor.takeLast(it) })
        assertEquals(pasted, history.popMatching(editor.length - 1) { editor.dropLast(1).takeLast(it) })
        assertNull(history.popMatching(8) { error("no earlier commit") })
    }

    @Test fun movingToAnIdenticalWordDoesNotAuthorizeDeletingIt() {
        val history = EditorCommitHistory()
        history.recordPaste("你好", 2, allowed = true)
        assertNull(history.popMatching(2) { "你好" })
    }

    @Test fun aChangedOrUnreadableSuffixCannotUndoUnrelatedText() {
        for (suffix in listOf("新内容", "旧", null)) {
            val history = EditorCommitHistory()
            history.recordPaste("旧", 0, allowed = true)
            history.recordPaste("前文旧", 1, allowed = true)
            assertNull(history.popMatching(4) { suffix })
            assertNull(history.popMatching(1) { "旧" })
        }
    }

    @Test fun protectedFieldsAndUnverifiableClipsDoNotLeaveAnUndoTarget() {
        for ((clip, allowed) in listOf("private" to false, null to true, "z".repeat(4097) to true)) {
            val history = EditorCommitHistory()
            history.recordPaste("earlier", 0, allowed = true)
            history.recordPaste(clip, 7, allowed)
            assertNull(history.popMatching(7) { error("do not query the field") })
        }
    }
}
