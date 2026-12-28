// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.bar.CandidateChipType
import org.junit.Assert.*
import org.junit.Test

class StripReadingQualityTest {
    private fun rank(page: StripEntries, first: Boolean = true, pins: Set<String> = emptySet(),
                     types: Map<Int, CandidateChipType> = emptyMap(), verified: List<String> = listOf("沃集鲜")) {
        val quality = StripReadingQuality("wojixian", verified, pins, types, null)
        quality.rank(page, literal = true, firstPage = first, partial = false, previousCode = "") { _, _ ->
            error("No lexicon available for backup scoring")
        }
    }

    @Test fun verifiedWordDropsOnlyUnsupportedGeneratedFragmentAndDefersNativeOne() {
        val labels = arrayOf("沃集鲜", "我既西安", "我既西安", "我既", "沃")
        val tickets = intArrayOf(0, GENERATED_SENTENCE_INDEX_BASE, 7, NATIVE_ALTERNATIVE_INDEX_BASE, 9)
        val page = StripEntries(labels, tickets)
        rank(page)
        assertArrayEquals(arrayOf("沃集鲜", "沃", "我既西安", "我既"), page.words)
        assertArrayEquals(intArrayOf(0, 9, 7, NATIVE_ALTERNATIVE_INDEX_BASE), page.ids)
        assertEquals(5, labels.size)
        assertEquals(GENERATED_SENTENCE_INDEX_BASE, tickets[1])
    }

    @Test fun contactsPinnedEntriesAndLearnedWordsRetainTheirSelectionIdentity() {
        val words = arrayOf("沃集鲜", "我既", "我把", "你将", "沃")
        val ids = intArrayOf(0, 13, 19, LEARNED_INDEX_BASE, 24)
        val page = StripEntries(words.copyOf(), ids.copyOf())
        rank(page, pins = setOf("我把"), types = mapOf(13 to CandidateChipType.CONTACT))
        assertArrayEquals(words, page.words)
        assertArrayEquals(ids, page.ids)
    }

    @Test fun laterPagesAndUnverifiedHeadsKeepEngineOrder() {
        for (first in listOf(false, true)) {
            val page = StripEntries(arrayOf("沃集鲜", "我既", "沃"), intArrayOf(2, 6, 8))
            rank(page, first, verified = if (first) emptyList() else listOf("沃集鲜"))
            assertArrayEquals(arrayOf("沃集鲜", "我既", "沃"), page.words)
            assertArrayEquals(intArrayOf(2, 6, 8), page.ids)
        }
    }
}
