// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.MathSymbolSuggestions
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.candidates.expanded.ExpandedDedup
import org.junit.Assert.*
import org.junit.Test

class MathSymbolSuggestionsTest {
    @Test fun exactOperatorNamesUseTheSameGlyphForBothKeyboards() {
        val cases = mapOf(
            ">" to "dayuhao", "<" to "xiaoyuhao", "=" to "denghao dengyuhao",
            "≠" to "budenghao budengyu budengyuhao",
            "≥" to "dayudengyu dayudengyuhao dayuhuodengyu dayuhuodengyuhao",
            "≤" to "xiaoyudengyu xiaoyudengyuhao xiaoyuhuodengyu xiaoyuhuodengyuhao",
            "≈" to "yuedenghao yuedengyu yuedengyuhao",
            "+" to "jiahao", "-" to "jianhao", "×" to "chenghao", "÷" to "chuhao",
            "±" to "zhengfuhao", "%" to "baifenhao", "√" to "genhao",
        )
        for ((glyph, names) in cases) for (name in names.split(' ')) {
            val entry = requireNotNull(MathSymbolSuggestions.find(name))
            assertEquals(entry.name.length, entry.reading.split(' ').size)
            assertEquals(entry, MathSymbolSuggestions.find(NineKeyCandidateRules.encodeDigits(name)))
            assertEquals(name, glyph, MathSymbolSuggestions.match(name))
            assertEquals(name, glyph, MathSymbolSuggestions.match(NineKeyCandidateRules.encodeDigits(name)))
        }
        assertEquals(">", MathSymbolSuggestions.match("3298426"))
        assertEquals("<", MathSymbolSuggestions.match("942698426"))
        assertEquals(">", MathSymbolSuggestions.match("Da'Yu Hao"))
    }

    @Test fun ordinaryWordsAndPartialOrMixedCodesDoNotTrigger() {
        for (code in listOf("dayu", "xiaoyu", "dengyu", "dyh", "dayuha", "dayuhaoma",
                "dayu>hao", "da3yuhao", "大于hao", "329842", "32984266", "3298hao")) {
            assertNull(code, MathSymbolSuggestions.match(code))
        }
    }

    @Test fun symbolKeepsTheLeadingWordAndAWholeReadingTicketAcrossBothSurfaces() {
        val page = StripEntries(arrayOf("大于号", "大鱼", ">", ">"), intArrayOf(9, 6, 3, 0))
        page.offerMathSymbol(">")
        assertEquals(listOf("大于号", ">", "大鱼"), page.words.toList())
        assertEquals(listOf(9, MATH_SYMBOL_INDEX, 6), page.ids.toList())
        assertTrue(isCommonIndex(page.ids[1]))
        assertEquals(MATH_SYMBOL_INDEX, ExpandedDedup.pinnedIndex(1, page.ids[1]))
        val focused = StripPublication.focusedPage(page.words, page.ids, 0..2, emptySet(),
            emptyList(), "大于号", null) { false }
        assertEquals(listOf("大于号", ">"), focused.words.toList())
        assertEquals(listOf(9, MATH_SYMBOL_INDEX), focused.ids.toList())
    }

    @Test fun aLearnedLeaderIsPreservedAndAnEmptyPageCanStillOfferTheSymbol() {
        val page = StripEntries(arrayOf(">", "大于号"), intArrayOf(1, 2))
        page.offerMathSymbol(">")
        assertEquals(listOf(">", "大于号"), page.words.toList())
        assertEquals(listOf(MATH_SYMBOL_INDEX, 2), page.ids.toList())
        val empty = StripEntries(emptyArray(), intArrayOf())
        empty.offerMathSymbol("<")
        assertEquals("<", empty.words.single())
        assertEquals(MATH_SYMBOL_INDEX, empty.ids.single())
    }

    @Test fun pendingChipAndWidthVariantsAreReplacedWithOneSelectableSymbol() {
        val pending = StripEntries(arrayOf("da yu hao"), intArrayOf(NineKeyLocalCandidates.PLACEHOLDER_INDEX))
        pending.offerMathSymbol(">")
        assertEquals(listOf(">"), pending.words.toList())
        assertEquals(listOf(MATH_SYMBOL_INDEX), pending.ids.toList())
        val page = StripEntries(arrayOf("等号", "＝", "=", "等好"), intArrayOf(1, 2, 3, 4))
        page.offerMathSymbol("=")
        assertEquals(listOf("等号", "=", "等好"), page.words.toList())
        assertEquals(listOf(1, MATH_SYMBOL_INDEX, 4), page.ids.toList())
        val named = StripEntries(arrayOf("等于好", "等于号"), intArrayOf(1, 2))
        named.offerMathSymbol("=", "等于号")
        assertEquals(listOf("等于号", "=", "等于好"), named.words.toList())
        assertEquals(listOf(MATH_NAME_INDEX, MATH_SYMBOL_INDEX, 1), named.ids.toList())
    }
}
