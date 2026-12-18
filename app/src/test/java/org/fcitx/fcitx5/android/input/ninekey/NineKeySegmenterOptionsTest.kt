/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeySegmenter
import org.fcitx.fcitx5.android.input.candidates.NineKeySyllables
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B44/B45/B49: the DP has explicit switches for ordering ("最长优先", "单读音优先") and for the
 * beam budget, while the default options must stay byte-for-byte compatible with the shipped
 * ordering.
 */
class NineKeySegmenterOptionsTest {

    private fun table() = NineKeySyllables.forTests(
        listOf(
            NineKeySyllables.Entry("ni", "64", 100),
            NineKeySyllables.Entry("n", "6", 1000),
            NineKeySyllables.Entry("g", "4", 1000),
            NineKeySyllables.Entry("ge", "43", 1000),
            NineKeySyllables.Entry("he", "43", 900),
            NineKeySyllables.Entry("e", "3", 10),
        )
    )

    @Test
    fun defaultOrderIsStillScoreFirst() {
        // n + g (1e6) beats the single ni (1e2): the legacy ranking must not change.
        val best = NineKeySegmenter.segment("64", table()).first()
        assertEquals(listOf("n", "g"), best.syllables)
    }

    @Test
    fun preferLongestPutsFewerSyllablesFirst() {
        val best = NineKeySegmenter.segment(
            "64",
            table(),
            NineKeySegmenter.SegmentOptions(preferLongest = true)
        ).first()
        assertEquals(listOf("ni"), best.syllables)
    }

    @Test
    fun preferSingleReadingAvoidsSyllablesThatShareACode() {
        val defaultBest = NineKeySegmenter.segment("43", table()).first()
        assertEquals(listOf("ge"), defaultBest.syllables)
        val singleReadingBest = NineKeySegmenter.segment(
            "43",
            table(),
            NineKeySegmenter.SegmentOptions(preferSingleReading = true)
        ).first()
        // ge/he both live under 43, so the unambiguous g + e path wins instead.
        assertEquals(listOf("g", "e"), singleReadingBest.syllables)
    }

    @Test
    fun legacyOverloadEqualsExplicitDefaultOptions() {
        val table = table()
        assertEquals(
            NineKeySegmenter.segment("4343", table, limit = 5, relativeThreshold = 7.5),
            NineKeySegmenter.segment(
                "4343",
                table,
                NineKeySegmenter.SegmentOptions(limit = 5, relativeThreshold = 7.5)
            )
        )
    }

    @Test
    fun limitAndThresholdStillTrimTheTail() {
        val table = table()
        val all = NineKeySegmenter.segment("4343", table, limit = 12)
        assertTrue(all.size <= 12)
        val tight = NineKeySegmenter.segment("4343", table, limit = 12, relativeThreshold = 0.0)
        // Only paths tied with the best one survive a zero threshold.
        assertEquals(all.first().score, tight.first().score, 1e-9)
        assertTrue(tight.size <= all.size)
        assertNotEquals(0, all.size)
    }
}
