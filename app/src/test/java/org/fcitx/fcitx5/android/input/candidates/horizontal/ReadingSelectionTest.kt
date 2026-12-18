// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.CandidateNormalizer
import org.junit.Assert.*
import org.junit.Test

class ReadingSelectionTest {
    @Test fun keepFirstTicketAcrossEquivalentWordsWithoutMutatingTheSource() {
        val words = arrayOf("Ａ", "A", "满意", "满\u200B意", "曼", "曼")
        val ids = intArrayOf(9, 2, -90, 4, 8, 3)
        val (text, tickets) = CandidateNormalizer.dedupeIndexed(words, ids)
        assertArrayEquals(arrayOf("Ａ", "满意", "曼"), text)
        assertArrayEquals(intArrayOf(9, -90, 8), tickets)
        assertEquals("A", words[1])
        assertEquals(2, ids[1])
        val again = CandidateNormalizer.dedupeIndexed(text, tickets)
        assertSame(text, again.first)
        assertSame(tickets, again.second)
    }

    @Test fun nativeSingleCharactersAndPairsOutrankGuessesAndWrongReadings() {
        val words = arrayOf("满意", "马", "满", "慢意", "慢", "满溢", "马意", "漫议", "曼怡")
        val ids = intArrayOf(4, 5, 8, -1, -2, 2, 1, 10, -3)
        val kept = ReadingPresentation.twoSyllableChoices(words, ids, listOf("满意"),
            listOf("满", "慢", "漫"), listOf("意", "溢", "议"), "manyi",
            { it == "曼怡" }, { if (it == "马意") "mayi" else null }, { it < 0 })
        assertEquals(listOf("满意", "满溢", "漫议", "满", "马", "慢", "曼怡"), kept)
    }

    @Test fun firstLetterChangeDoesNotCarryThePreviousPrefixIntoTheNextFrame() {
        val stable = StableStrip()
        val old = arrayOf("不", "把", "吧")
        stable.apply("b", old, old.copyOf(), intArrayOf(1, 2, 3), 3)
        val current = arrayOf("把", "吧", "巴", "不")
        val ids = intArrayOf(90, 91, 92, 93)
        stable.apply("ba", current.copyOf(), current, ids, 3)
        assertEquals("把", current.first())
        assertEquals(90, ids.first())
    }
}
