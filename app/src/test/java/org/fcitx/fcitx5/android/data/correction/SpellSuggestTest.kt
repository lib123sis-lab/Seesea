// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.correction

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpellSuggestTest {
    private val lexicon = mapOf(
        "hao" to listOf("好"),
        "xiang" to listOf("想"),
        "chi" to listOf("吃"),
        "fan" to listOf("饭"),
    )

    @Test
    fun duplicatedVowelMarksTheSecondOAndSuggestsHao() {
        val result = SpellSuggest.suggest("nihaoo", lexicon = lexicon)
        assertEquals(1, result.size)
        assertEquals(5, result.single().index)
        assertEquals("o", result.single().wrong)
        assertEquals(listOf("好"), result.single().suggestions)
    }

    @Test
    fun validPinyinSentenceDoesNotProduceAWholeSentenceSuggestion() {
        assertTrue(SpellSuggest.suggest("woxiangchifan", lexicon = lexicon).isEmpty())
    }

    @Test
    fun disabledSwitchProducesNoSuggestion() {
        assertTrue(SpellSuggest.suggest("nihaoo", enabled = false, lexicon = lexicon).isEmpty())
    }

    @Test
    fun settingsDefaultToSuggestOnly() {
        assertTrue(SpellSuggest.DEFAULT_ENABLED)
        // 2026-11-26：出厂只开「仅建议」，自动应用要用户切到「自动纠正」才开启。
        assertFalse(SpellSuggest.DEFAULT_AUTOCORRECT)
    }

    @Test
    fun duplicateIsOnlyOneCharacterLong() {
        val suggestion = SpellSuggest.suggest("nihaoo", lexicon = lexicon).single()
        assertEquals(1, suggestion.wrong.length)
        assertTrue(suggestion.suggestions.all { it.length == 1 })
    }
}
