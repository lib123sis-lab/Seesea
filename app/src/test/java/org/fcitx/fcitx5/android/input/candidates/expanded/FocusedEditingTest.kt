package org.fcitx.fcitx5.android.input.candidates.expanded

import org.junit.Assert.*
import org.junit.Test

class FocusedEditingTest {
    @Test fun replaceOnlyTappedSyllable() {
        val suggestions = listOf("可不可以", "苦不可言")
        fun choices(position: Int) = FocusedOptions.edits(suggestions, position, 4, listOf("别", "比")) { false }
        assertEquals(listOf("不", "别"), choices(1).map { it.label })
        assertEquals(listOf("可不可以", "可别可以"), choices(1).map { it.phrase })
        assertEquals(listOf("以", "言"), choices(3).map { it.label })
        assertTrue(choices(0).isEmpty())
    }
    @Test fun skipHiddenAndMisaligned() {
        assertTrue(FocusedOptions.edits(listOf("可不可以"), 2, 3, listOf("看")) { false }.isEmpty())
        assertEquals(listOf("好"), FocusedOptions.edits(listOf("你好"), 1, 2, listOf("号")) { it == "你号" }.map { it.label })
    }
}
