// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.junit.Assert.*
import org.junit.Test

class CandidateTicketTest {
    private val editor = String(charArrayOf('a'))
    private val ticket = CandidateTicket(2, "你", 3, 4, 5, editor)

    @Test fun segmentedTapExpiresOnBackspaceRepinningFocusOrRepeat() {
        fun bind() = LocalCandidateTap(editor, 4, 5, "426", "gan", "gan")
        val tap = bind()
        assertTrue(tap.consume(editor, 4, 5, "426", "gan", "gan"))
        assertFalse(tap.consume(editor, 4, 5, "426", "gan", "gan"))
        assertFalse(bind().consume(editor, 4, 5, "42", "ga", "ga"))
        assertFalse(bind().consume(editor, 4, 5, "426", "han", "han"))
        assertFalse(bind().consume(Any(), 4, 5, "426", "gan", "gan"))
        assertFalse(bind().consume(editor, 4, 6, "426", "gan", "gan"))
    }

    @Test fun onlyOriginalEditorAndRevisionCanSelect() {
        assertTrue(ticket.current(3, 4, 5, editor, true))
        assertFalse(ticket.current(4, 4, 5, editor, true))
        assertFalse(ticket.current(3, 6, 5, editor, true))
        assertFalse(ticket.current(3, 4, 6, editor, true))
        assertFalse(ticket.current(3, 4, 5, String(charArrayOf('a')), true))
        assertFalse(ticket.current(3, 4, 5, null, true))
        assertFalse(ticket.current(3, 4, 5, editor, false))
    }

    @Test fun learnedPromotionPreservesEngineIndexBeforeReordering() {
        val texts = arrayOf("你好", "尼号", "你", "你")
        val indices = intArrayOf(0, 3, 9, 11)
        assertEquals(3, CandidateTicket.learnedSelectionIndex("尼号", texts, indices, -104001))
        assertEquals(9, CandidateTicket.learnedSelectionIndex("你", texts, indices, -104002))
        assertEquals(-104003, CandidateTicket.learnedSelectionIndex("个人词", texts, indices, -104003))
    }
}
