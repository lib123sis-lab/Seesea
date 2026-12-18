/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CandidateFormatSuggestionsTest {

    private fun texts(input: String, max: Int = 3) =
        CandidateFormatSuggestions.suggest(input, max).map { it.text }

    @Test
    fun yyyyMMddBecomesDate() {
        assertEquals("2026-11-25", texts("20261125").first())
    }

    @Test
    fun invalidDateIsNotSuggested() {
        assertTrue(texts("20260231").none { it.contains("-") })
    }

    @Test
    fun hhmmBecomesTime() {
        assertEquals("12:30", texts("1230").first())
    }

    @Test
    fun invalidTimeIsNotSuggested() {
        assertTrue(texts("2460").none { it.contains(":") })
    }

    @Test
    fun longNumberGetsGroupedAndAmount() {
        assertEquals(listOf("12,345", "¥12,345"), texts("12345"))
    }

    @Test
    fun maxIsRespectedAndDuplicatesDropped() {
        assertEquals(1, texts("12345678", 1).size)
        assertEquals(texts("12345").distinct(), texts("12345"))
    }

    @Test
    fun nonDigitsAreIgnored() {
        assertTrue(texts("12ab34").isEmpty())
    }

    @Test
    fun nineKeyPinyinDigitsNeverBecomeMoney() {
        // 真机事故：九键 17 位拼音 T9 串被印成 ¥94,363,342,696,645,362。
        val pinyinDigits = "94363342696645362"
        assertTrue(CandidateFormatSuggestions.suggest(pinyinDigits, literalDigits = false).isEmpty())
        // 反过来：含 0/1 的串（拼音里没有这两个键）仍按数字处理，日期照常给出。
        assertTrue(CandidateFormatSuggestions.suggest("20261123", literalDigits = false)
            .any { it.kind == CandidateFormatSuggestions.Kind.DATE })
    }

    @Test
    fun amountStaysWithinAPlausibleRange() {
        // 5–11 位才当金额；12 位以上只给千分位，不再加 ¥。
        assertTrue(CandidateFormatSuggestions.suggest("12345").any { it.kind == CandidateFormatSuggestions.Kind.AMOUNT })
        assertTrue(CandidateFormatSuggestions.suggest("123456789012")
            .none { it.kind == CandidateFormatSuggestions.Kind.AMOUNT })
    }
}
