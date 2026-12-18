// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.correction

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 二.4 26 键拼写建议接线单测：门槛、只收单字、最多 3 个、默认仅建议。
 */
class SpellChipsTest {

    private val lexicon = mapOf(
        "hao" to listOf("好", "号"),
        "xiang" to listOf("想"),
    )

    private fun suggest(text: String) = SpellSuggest.suggest(text, lexicon = lexicon)

    @Test
    fun nihaooYieldsSingleCharacterHaoChip() {
        val chips = SpellChips.collect(
            preedit = "nihaoo",
            engineCandidates = 0,
            enabled = true,
            autocorrect = false,
            suggestions = suggest("nihaoo")
        )
        assertEquals(listOf("好", "号"), chips.map { it.word })
        // G6：nihaoo 是同音节多写一个字母，置信度 1.0。
        assertEquals(listOf(1.0, 1.0), chips.map { it.confidence })
        assertEquals("o", SpellChips.wrongChar(suggest("nihaoo")))
    }

    @Test
    fun disabledPrefProducesNoChips() {
        assertTrue(
            SpellChips.collect("nihaoo", 0, enabled = false, autocorrect = false, suggestions = suggest("nihaoo"))
                .isEmpty()
        )
    }

    @Test
    fun autocorrectNeverChangesTheChipSet() {
        // 「自动改字」只是设置位：本路径只建议，两种状态给同一组 chip，绝不自动上屏。
        val off = SpellChips.collect("nihaoo", 0, enabled = true, autocorrect = false, suggestions = suggest("nihaoo"))
        val on = SpellChips.collect("nihaoo", 0, enabled = true, autocorrect = true, suggestions = suggest("nihaoo"))
        assertEquals(off, on)
    }

    @Test
    fun engineCandidatesSuppressSpellChips() {
        // 引擎已经能映射成合法拼音/词，不叠加拼写建议。
        assertFalse(SpellChips.isEligible("nihaoo", engineCandidates = 1))
        assertTrue(
            SpellChips.collect("nihaoo", 1, enabled = true, autocorrect = false, suggestions = suggest("nihaoo"))
                .isEmpty()
        )
    }

    @Test
    fun ineligiblePreeditIsIgnored() {
        assertFalse(SpellChips.isEligible("", 0))
        assertFalse(SpellChips.isEligible("n", 0))
        assertFalse(SpellChips.isEligible("ni hao", 0))
        assertFalse(SpellChips.isEligible("nihao1", 0))
        assertFalse(SpellChips.isEligible("a".repeat(SpellChips.MAX_LETTERS + 1), 0))
        assertTrue(SpellChips.isEligible(" Nihaoo ", 0))
    }

    @Test
    fun wholeSentenceSuggestionsAreDropped() {
        val suggestion = SpellSuggest.Suggestion(5, "o", listOf("你好", "好", "号"))
        val chips = SpellChips.collect("nihaoo", 0, true, false, listOf(suggestion))
        assertEquals(listOf("好", "号"), chips.map { it.word })
        // 手工构造的 Suggestion 默认是 NEAR_SOUND。
        assertEquals(listOf(0.5, 0.5), chips.map { it.confidence })
    }

    @Test
    fun chipsAreDeduplicatedAndCappedAtThree() {
        val suggestions = listOf(
            SpellSuggest.Suggestion(3, "a", listOf("一", "二", "三")),
            SpellSuggest.Suggestion(4, "b", listOf("三", "四", "五")),
        )
        val chips = SpellChips.collect("nihaoo", 0, true, false, suggestions)
        assertEquals(3, chips.size)
        assertEquals(listOf("一", "二", "三"), chips.map { it.word })
        assertEquals("a", SpellChips.wrongChar(suggestions))
    }

    @Test
    fun validPinyinProducesNoChips() {
        assertTrue(
            SpellChips.collect("nihaoo", 0, true, false, suggest("nihaoo")).isNotEmpty()
        )
        assertTrue(
            SpellChips.collect("nihaoo", 0, true, false, suggest("woxiangchifan")).isEmpty()
        )
    }
}
