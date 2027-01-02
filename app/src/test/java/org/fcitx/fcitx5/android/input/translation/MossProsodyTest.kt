// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import org.junit.Assert.*
import org.junit.Test

class MossProsodyTest {
    private val syllable = ShortArray(480 * 5) { if (it % 2 == 0) 8000 else -8000 }
    private fun silence(count: Int) = ShortArray(480 * count)

    @Test fun shortenInternalGapsOnly() {
        val raw = silence(40) + syllable + silence(44) + syllable + silence(35) + syllable + silence(52)
        val take = MossProsody.smooth("Bonjour", raw, 8000)
        assertEquals(44, take.longestGap)
        assertArrayEquals(silence(40) + syllable + silence(15) + syllable + silence(15) + syllable + silence(52), take.pcm)
    }

    @Test fun preservePunctuationAndNormalPauses() {
        val raw = syllable + silence(44) + syllable
        assertSame(raw, MossProsody.smooth("Oui, merci.", raw, 8000).pcm)
        val short = syllable + silence(30) + syllable
        assertSame(short, MossProsody.smooth("Hello!", short, 8000).pcm)
    }
}
