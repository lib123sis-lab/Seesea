/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeySegmenter
import org.fcitx.fcitx5.android.input.candidates.NineKeySyllables
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #9/#12: the DP keeps its beams for well-formed runs; greedy and mixed splits only take over
 * when the syllable inventory cannot explain the whole run, and non-digit input is sanitized
 * before any table lookup.
 */
class NineKeySegmenterFallbackTest {

    private fun table(): NineKeySyllables = NineKeySyllables.forTests(
        listOf(
            NineKeySyllables.Entry("ni", "64", 100),
            NineKeySyllables.Entry("hao", "426", 100),
            NineKeySyllables.Entry("ke", "53", 100),
            NineKeySyllables.Entry("ge", "43", 100),
            NineKeySyllables.Entry("de", "33", 100),
            NineKeySyllables.Entry("shi", "744", 100),
            NineKeySyllables.Entry("yan", "926", 100),
            NineKeySyllables.Entry("ce", "23", 100),
            NineKeySyllables.Entry("ba", "22", 100),
            NineKeySyllables.Entry("ta", "82", 100),
            NineKeySyllables.Entry("wo", "96", 100),
            NineKeySyllables.Entry("mian", "6426", 50),
        )
    )

    @Test
    fun dpStillWinsForWellFormedRuns() {
        val segmentations = NineKeySegmenter.segment("64426", table())
        assertTrue(segmentations.isNotEmpty())
        assertEquals(listOf("ni", "hao"), segmentations.first().syllables)
        assertEquals("nh", segmentations.first().initials)
        assertTrue("DP must keep more than one beam", segmentations.size >= 2)
    }

    @Test
    fun greedyResolvesSimpleRunsAndFailsOnUncoveredDigits() {
        assertNotNull(NineKeySegmenter.segmentGreedy("64426", table()))
        assertEquals(
            listOf("ni", "hao"),
            NineKeySegmenter.segmentGreedy("64426", table())!!.syllables
        )
        assertNull(
            "5 cannot start any syllable in this table",
            NineKeySegmenter.segmentGreedy("53543", table())
        )
    }

    @Test
    fun mixedSplitCoversInitialsWithoutVowels() {
        val mixed = NineKeySegmenter.segmentMixed("53543", table())
        assertTrue("mixed split must produce paths, got $mixed", mixed.isNotEmpty())
        assertTrue(
            "53543 should be covered by three or more segments, got ${mixed.first().syllables}",
            mixed.first().syllables.size >= 3
        )
    }

    @Test
    fun nonDigitCharactersAreIgnoredEverywhere() {
        val clean = NineKeySegmenter.segment("64426", table())
        val polluted = NineKeySegmenter.segment("64426x", table())
        assertEquals(clean.map { it.preedit }, polluted.map { it.preedit })

        assertEquals(
            NineKeySegmenter.segmentGreedy("64426", table())!!.syllables,
            NineKeySegmenter.segmentGreedy("64a426", table())!!.syllables
        )
    }

    @Test
    fun emptyAndUnrelatedInputReturnsNoPaths() {
        assertTrue(NineKeySegmenter.segment("", table()).isEmpty())
        assertTrue(NineKeySegmenter.segment("abc", table()).isEmpty())
        assertNull(NineKeySegmenter.segmentGreedy("abc", table()))
        assertTrue(NineKeySegmenter.segmentMixed("abc", table()).isEmpty())
    }
}
