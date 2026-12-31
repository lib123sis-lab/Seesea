// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline

import org.junit.Assert.*
import org.junit.Test

class InkConsensusTest {
    private val high = floatArrayOf(4f, 0f)
    private val labels = intArrayOf('语'.code, '雨'.code)
    private fun decide(seq: FloatArray, raster: FloatArray) =
        InkConsensus.choose(seq, raster, FloatArray(2), labels)

    @Test fun bothPathsAndClearMarginRequired() {
        assertEquals("语", decide(high, high))
        assertNull(decide(high, high.reversedArray()))
        assertNull(decide(floatArrayOf(0.9f, 0f), floatArrayOf(1.5f, 0f)))
        assertNull(decide(high, floatArrayOf(Float.NaN, 1f)))
        assertNull(InkConsensus.choose(high, high, FloatArray(2), intArrayOf('A'.code, 'B'.code)))
    }

    @Test fun lineVoteReusesFullAlphabetIncludingARejectedAgreement() {
        // The visible top three exclude non-Han characters. Consensus must still
        // compare them for the individual path winner and the confidence margin.
        val alphabet = intArrayOf('汉'.code, '汗'.code, 'h'.code)
        fun check(seq: FloatArray, raster: FloatArray, expected: String?) {
            val prior = FloatArray(alphabet.size)
            val words = ArrayList<String>()
            val margins = DoubleArray(3)
            val vote = InkConsensus.scoreGlyph(seq, raster, prior, alphabet,
                words, margins, null, false, true)
            assertEquals(listOf("汉", "汗"), words)
            assertEquals(expected, vote)
            assertEquals(InkConsensus.choose(seq, raster, prior, alphabet), vote)
            val bounded = ArrayList<String>()
            val other = DoubleArray(3)
            assertNull(InkConsensus.scoreGlyph(seq, raster, prior, alphabet,
                bounded, other, null, false, false))
            assertEquals(words, bounded)
            assertArrayEquals(margins, other, 0.0)
        }
        val clear = floatArrayOf(4f, 1f, 0f)
        check(clear, clear, "汉")
        check(floatArrayOf(4f, 1f, 5f), clear, null)
        check(floatArrayOf(4f, 1f, 3f), floatArrayOf(4f, 1f, 3f), null)
        check(floatArrayOf(4f, 1f, Float.NaN), clear, null)
    }

    @Test fun reorderIsStableAndCannotIntroduceGlyphs() {
        fun entry(s: String) = HandwritingFusion.Fused(s, 0f, 0f, 0f, 0f)
        val base = listOf(entry("雨"), entry("遇"), entry("语"))
        assertSame(base, HandwritingFusion.confirmedOrder(base, "于"))
        assertEquals(listOf("语","雨","遇"), HandwritingFusion.confirmedOrder(base, "语").map { it.text })
        assertTrue(HandwritingFusion.confirmedOrder(emptyList(), "语").isEmpty())
        val phrase = listOf(entry("雨天")) + base
        assertSame(phrase, HandwritingFusion.confirmedOrder(phrase, "语"))
    }
}
