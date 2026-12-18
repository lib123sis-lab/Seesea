/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.ranking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 二.5: the pure-function contract behind the typed follow-up chips in the nine-key strip.
 *
 * The wiring keeps two sources in one row — bigram predictions (at most two, strongest first) and
 * the POS-typed follow-ups from [AssociativeSuggestion] (topped up to the cap) — and the keyboard
 * publishes the result verbatim, so these assertions are the user-visible behaviour.
 */
class AssociativeSuggestionWiringTest {

    private val pos = JiebaPos.PLACEHOLDER

    private val emoji = setOf("😊", "👍", "🙏", "❤️", "😂")

    @Test
    fun predictionsKeepAtMostTwoSlots() {
        val chips = AssociativeSuggestionWiring.chips("谢谢", listOf("a", "b", "c"), pos)
        assertEquals(listOf("a", "b"), chips.take(2))
        assertFalse("third prediction must not be published", chips.contains("c"))
        assertEquals(5, chips.size)
    }

    @Test
    fun typedRowsFillTheRestOfTheRow() {
        val chips = AssociativeSuggestionWiring.chips("谢谢", emptyList(), pos)
        assertTrue("二.5 promises 3..5 follow-ups, got $chips", chips.size in 3..5)
        assertTrue("thanks should offer emoji, got $chips", chips.any { it in emoji })
    }

    @Test
    fun rowNeverExceedsFiveAndStaysUnique() {
        val chips = AssociativeSuggestionWiring.chips(
            "谢谢",
            listOf("谢谢", "明天", "，", "a", "b"),
            pos,
        )
        assertTrue("row must stay at five chips, got $chips", chips.size <= 5)
        assertEquals("chips must be unique, got $chips", chips.size, chips.distinct().size)
    }

    @Test
    fun disabledPrefPublishesNothing() {
        assertTrue(
            AssociativeSuggestionWiring.chips("谢谢", listOf("a"), pos, enabled = false).isEmpty()
        )
    }

    @Test
    fun blankOrPunctuationAnchorPublishesNothing() {
        assertTrue(AssociativeSuggestionWiring.chips("", emptyList(), pos).isEmpty())
        assertTrue(AssociativeSuggestionWiring.chips("   ", emptyList(), pos).isEmpty())
        // Tapping a punctuation chip must not chain into another punctuation row.
        assertTrue(AssociativeSuggestionWiring.chips("，", emptyList(), pos).isEmpty())
        assertTrue(AssociativeSuggestionWiring.chips("😊", emptyList(), pos).isEmpty())
    }

    @Test
    fun operatorAnchorStillOffersFormulas() {
        val chips = AssociativeSuggestionWiring.chips("=", emptyList(), pos)
        assertEquals("=SUM()", chips.first())
        assertTrue("operator should offer a formula row, got $chips", chips.size >= 3)
    }

    @Test
    fun zeroLimitReturnsNothing() {
        assertTrue(AssociativeSuggestionWiring.chips("谢谢", emptyList(), pos, limit = 0).isEmpty())
    }

    @Test
    fun dateAnchorKeepsDateFragments() {
        val chips = AssociativeSuggestionWiring.chips("明天", emptyList(), pos)
        assertTrue("date anchor must keep the fragment, got $chips", chips.size in 3..5)
        assertTrue("first fragment must extend 明天, got $chips", chips.first().startsWith("明天"))
    }

    @Test
    fun unknownPosStillGetsThePromisedThreeRows() {
        // Before the jieba table warms, 天气 has no tag; the row must still be 3–5 chips.
        val chips = AssociativeSuggestionWiring.chips("天气", emptyList(), JiebaPos.EMPTY)
        assertTrue("unknown POS must top up to three, got $chips", chips.size in 3..5)
    }
}
