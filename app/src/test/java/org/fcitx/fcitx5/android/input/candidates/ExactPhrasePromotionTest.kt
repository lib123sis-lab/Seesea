package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * m03782: minimal exact-code phrase promotion for the 26-key strip.
 *
 * Only the curated phrase matching the typed pinyin moves to the front; the rest of the strip
 * keeps its engine/aux order. There is deliberately no whole-table ranker pass here (the earlier
 * smartReorder experiment was rolled back for main-thread cost).
 */
class ExactPhrasePromotionTest {

    @Test
    fun exactCodePhraseWinsTheFirstChip() {
        val (outTexts, outIndices) = ExactPhrasePromotion.promote(
            arrayOf("星爸", "兴坝", "行吧"),
            intArrayOf(0, 1, -101_000),
            phrase = "行吧",
        )
        assertArrayEquals(arrayOf("行吧", "星爸", "兴坝"), outTexts)
        // The existing auxiliary chip carries its own index, so the tap still commits the phrase.
        assertArrayEquals(intArrayOf(-101_000, 0, 1), outIndices)
    }

    @Test
    fun phraseNotInjectedYetIsPrepended() {
        val (outTexts, outIndices) = ExactPhrasePromotion.promote(
            arrayOf("星爸", "兴坝"),
            intArrayOf(0, 1),
            phrase = "行吧",
        )
        assertArrayEquals(arrayOf("行吧", "星爸", "兴坝"), outTexts)
        assertArrayEquals(intArrayOf(-101_000, 0, 1), outIndices)
    }

    @Test
    fun otherCandidatesKeepTheirRelativeOrder() {
        val (outTexts, outIndices) = ExactPhrasePromotion.promote(
            arrayOf("星爸", "兴坝", "行吧", "醒吧"),
            intArrayOf(0, 1, -101_000, 2),
            phrase = "行吧",
        )
        assertArrayEquals(arrayOf("行吧", "星爸", "兴坝", "醒吧"), outTexts)
        assertArrayEquals(intArrayOf(-101_000, 0, 1, 2), outIndices)
    }

    @Test
    fun alreadyFirstIsLeftUntouched() {
        val texts = arrayOf("行吧", "星爸")
        val indices = intArrayOf(-101_000, 0)
        val (outTexts, outIndices) = ExactPhrasePromotion.promote(texts, indices, phrase = "行吧")
        // No allocation / no reshuffle when the phrase is already first.
        assertSame(texts, outTexts)
        assertSame(indices, outIndices)
    }

    @Test
    fun noExactPhraseChangesNothing() {
        val texts = arrayOf("星爸", "兴坝")
        val indices = intArrayOf(0, 1)
        val (outTexts, outIndices) = ExactPhrasePromotion.promote(texts, indices, phrase = null)
        assertSame(texts, outTexts)
        assertSame(indices, outIndices)
        val (blankTexts, _) = ExactPhrasePromotion.promote(texts, indices, phrase = "  ")
        assertSame(texts, blankTexts)
    }

    @Test
    fun mismatchedArraySizesAreReturnedAsIs() {
        val texts = arrayOf("星爸", "行吧")
        val indices = intArrayOf(0)
        val (outTexts, outIndices) = ExactPhrasePromotion.promote(texts, indices, phrase = "行吧")
        assertSame(texts, outTexts)
        assertSame(indices, outIndices)
    }
}
