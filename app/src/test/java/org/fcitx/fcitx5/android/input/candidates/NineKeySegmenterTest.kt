/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NineKeySegmenterTest {
    @Test fun incrementalAppendDeleteReplaceAndTableChange() {
        val session = NineKeySegmenter.PrefixSession()
        val original = table()
        val run = "644266442664426"
        for (limit in listOf(4, 8)) {
            val opts = NineKeySegmenter.SegmentOptions(limit = limit)
            for (code in (1..run.length).map { run.take(it) } +
                (run.length downTo 1).map { run.take(it) } + listOf("6426", "64426", "64266", "6442664426")) {
                assertEquals(code, NineKeySegmenter.segment(code, original, opts), session.segment(code, original, opts))
            }
        }
        val other = table()
        assertEquals(NineKeySegmenter.segment(run, other), session.segment(run, other))
        session.clear()
        assertEquals(NineKeySegmenter.segment(run, other), session.segment(run, other))
    }


    private fun table(): NineKeySyllables = NineKeySyllables.forTests(
        listOf(
            NineKeySyllables.Entry("ni", "64", 50),
            NineKeySyllables.Entry("mi", "64", 12),
            NineKeySyllables.Entry("hao", "426", 43),
            NineKeySyllables.Entry("mian", "6426", 9),
            NineKeySyllables.Entry("a", "2", 5),
            NineKeySyllables.Entry("n", "6", 2),
        )
    )

    @Test
    fun splitsFullSyllables() {
        val result = NineKeySegmenter.segment("64426", table())
        assertEquals(listOf("ni", "hao"), result.first().syllables)
        assertEquals("ni hao", result.first().preedit)
        assertEquals("nh", result.first().initials)
    }

    @Test
    fun abbreviationUsesInitialsOfTheBestSegmentation() {
        val best = NineKeySegmenter.segment("64426", table()).first()
        assertEquals("64", NineKeyCandidateRules.encodeDigits(best.initials))
        assertEquals("64", NineKeyCandidateRules.encodeDigits("nh"))
        assertEquals("6", NineKeyCandidateRules.encodeDigits("n"))
    }

    @Test
    fun prefersFrequentReading() {
        val result = NineKeySegmenter.segment("64", table())
        assertEquals(listOf("ni"), result.first().syllables)
        assertTrue(result.any { it.syllables == listOf("mi") })
    }

    @Test
    fun returnsAtMostTopK() {
        val result = NineKeySegmenter.segment("64426", table(), limit = 2)
        assertTrue(result.size <= 2)
    }

    @Test
    fun emptyTableHasNoSegmentation() {
        assertTrue(NineKeySegmenter.segment("64426", NineKeySyllables.forTests(emptyList())).isEmpty())
    }

    @Test
    fun emptyDigitsHaveNoSegmentation() {
        assertTrue(NineKeySegmenter.segment("", table()).isEmpty())
    }

    @Test
    fun segmentationSelectionUsesStablePreedit() {
        val raw = listOf("qi si ri", "qi s i ri", "qi si r i")
        assertEquals(0, NineKeySegmenter.segmentationIndex(raw, "qi si ri"))
        assertEquals(1, NineKeySegmenter.segmentationIndex(raw, "qi s i ri"))
        assertEquals(2, NineKeySegmenter.segmentationIndex(raw, "qi si r i"))
        assertEquals(-1, NineKeySegmenter.segmentationIndex(raw, "zs"))
    }
}
