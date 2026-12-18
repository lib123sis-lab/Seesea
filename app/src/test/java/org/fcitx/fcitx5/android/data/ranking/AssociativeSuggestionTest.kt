/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.ranking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AssociativeSuggestionTest {

    private val pos = JiebaPos.PLACEHOLDER

    @Test
    fun dateWordsSuggestDateFragments() {
        val suggestions = AssociativeSuggestion.suggest("明天", pos)
        assertTrue(suggestions.isNotEmpty())
        assertEquals(AssociativeSuggestion.Type.DATE, suggestions.first().type)
        assertTrue(suggestions.any { it.text == "明天上午" })
        assertTrue(suggestions.any { it.text == "明天的" })
        assertTrue(suggestions.size <= AssociativeSuggestion.DEFAULT_LIMIT)
    }

    @Test
    fun thanksSuggestPunctuationOrEmoji() {
        val suggestions = AssociativeSuggestion.suggest("谢谢", pos)
        assertTrue(suggestions.any { it.type == AssociativeSuggestion.Type.PUNCTUATION })
        assertTrue(suggestions.any { it.type == AssociativeSuggestion.Type.EMOJI })
    }

    @Test
    fun operatorSuggestsFormulaSnippets() {
        val suggestions = AssociativeSuggestion.suggest("=", pos)
        assertEquals(AssociativeSuggestion.Type.FORMULA, suggestions.first().type)
        assertTrue(suggestions.any { it.text.startsWith("=SUM") })
    }

    @Test
    fun blankPreviousWordReturnsNothing() {
        assertTrue(AssociativeSuggestion.suggest("", pos).isEmpty())
        assertTrue(AssociativeSuggestion.suggest("  ", pos).isEmpty())
        assertTrue(AssociativeSuggestion.suggest("明天", pos, limit = 0).isEmpty())
    }

    @Test
    fun nounGetsSeparatorAndVerbGetsEmoji() {
        assertEquals("，", AssociativeSuggestion.suggest("天气", pos).first().text)
        val verb = AssociativeSuggestion.suggest("谢谢", pos)
        assertTrue(verb.any { it.type == AssociativeSuggestion.Type.EMOJI })
    }

    @Test
    fun limitsAndDeduplicates() {
        val suggestions = AssociativeSuggestion.suggest("明天", pos, limit = 3)
        assertEquals(3, suggestions.size)
        assertEquals(suggestions.size, suggestions.map { it.text }.distinct().size)
    }
}
