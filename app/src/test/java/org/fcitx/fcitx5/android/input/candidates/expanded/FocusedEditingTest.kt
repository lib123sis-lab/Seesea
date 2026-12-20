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
    @Test fun lastSyllableOffersOnlyItsCharactersAndKeepsThePrefix() {
        val edits = FocusedOptions.edits(listOf("我明天去上班", "我明天去伤疤"), 5, 6,
            listOf("版", "握", "半", "办", "帮"), linkedSetOf("班", "半", "版", "办", "伴"),
            FocusedOptions.MAX_EDITS) { it == "我明天去上半" }
        assertEquals(listOf("班", "版", "办", "伴"), edits.map { it.label })
        assertEquals("我明天去上版", edits[1].phrase)
        assertTrue(edits.all { it.phrase.startsWith("我明天去上") })
        assertTrue(FocusedOptions.isEdit(FocusedOptions.FIRST_ID - 119))
        assertFalse(FocusedOptions.isEdit(FocusedOptions.FIRST_ID - 120))
    }

    @Test fun skipHiddenAndMisaligned() {
        assertTrue(FocusedOptions.edits(listOf("可不可以"), 2, 3, listOf("看")) { false }.isEmpty())
        assertEquals(listOf("好"), FocusedOptions.edits(listOf("你好"), 1, 2, listOf("号")) { it == "你号" }.map { it.label })
    }
}
