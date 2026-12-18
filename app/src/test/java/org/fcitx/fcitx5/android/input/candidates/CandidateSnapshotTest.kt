/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * m02745: the strip snapshot is the single source of truth for the bar and the dropdown.
 */
class CandidateSnapshotTest {

    @Test
    fun injectedPhraseAndEmojiKeepTheirStripOrder() {
        val texts = arrayOf("星爸", "行吧", "辛巴", "\uD83D\uDE0A")
        val indices = intArrayOf(10, -101_000, 11, -99_998)
        val items = ExpandedSuperset.build(texts, indices) { _, index ->
            when {
                index <= -101_000 -> Layer.SENTENCE
                index == -99_998 -> Layer.EMOJI
                else -> Layer.PREFIX
            }
        }
        assertEquals(listOf("星爸", "行吧", "辛巴", "\uD83D\uDE0A"), items.map { it.text })
        assertEquals(Layer.SENTENCE, items[1].layer)
        assertTrue(items[3].isEmoji)
        assertFalse(items[0].isEmoji)
        assertEquals(-101_000, items[1].index)
    }

    @Test
    fun duplicateTextKeepsTheFirstOccurrence() {
        val items = ExpandedSuperset.build(
            arrayOf("行吧", "行吧", "星爸"),
            intArrayOf(-101_000, 7, 8),
        ) { _, _ -> Layer.SENTENCE }
        assertEquals(listOf("行吧", "星爸"), items.map { it.text })
        assertEquals(-101_000, items[0].index)
    }

    @Test
    fun blankTextsAreDropped() {
        val items = ExpandedSuperset.build(
            arrayOf("", " ", "行吧"),
            intArrayOf(0, 1, 2),
        ) { _, _ -> Layer.PREFIX }
        assertEquals(1, items.size)
        assertEquals("行吧", items[0].text)
    }

    @Test
    fun emptyInputProducesAnEmptyList() {
        assertTrue(ExpandedSuperset.build(emptyArray(), IntArray(0)) { _, _ -> Layer.PREFIX }.isEmpty())
    }

    @Test
    fun snapshotCarriesTheFramePreeditAndRemainder() {
        val snapshot = CandidateSnapshot(
            preedit = "xingba",
            remainder = "ba",
            items = ExpandedSuperset.build(arrayOf("行吧"), intArrayOf(-101_000)) { _, _ -> Layer.SENTENCE },
        )
        assertEquals("xingba", snapshot.preedit)
        assertEquals("ba", snapshot.remainder)
        assertEquals("行吧", snapshot.items.single().text)
    }

    @Test
    fun emojiLayerIsMarkedEvenWithAPositiveIndex() {
        val items = ExpandedSuperset.build(arrayOf("\uD83D\uDE00"), intArrayOf(3)) { _, _ -> Layer.EMOJI }
        assertTrue(items.single().isEmoji)
    }
}
