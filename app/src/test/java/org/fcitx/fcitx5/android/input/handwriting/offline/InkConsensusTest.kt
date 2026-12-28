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
