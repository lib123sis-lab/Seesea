/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.input.candidates.expanded.ExpandedPageState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * m02745: the dropdown must be a superset of the strip, without duplicates, with emoji last.
 */
class ExpandedSupersetTest {

    private fun item(text: String, index: Int, layer: Layer): SnapshotItem =
        SnapshotItem(text = text, index = index, layer = layer, isEmoji = layer == Layer.EMOJI)

    private val strip = listOf(
        item("行吧", -101_000, Layer.SENTENCE),
        item("星爸", 10, Layer.SENTENCE),
        item("辛巴", 11, Layer.PREFIX),
        item("😊", -99_998, Layer.EMOJI),
    )

    @After
    fun tearDown() {
        ExpandedPageState.resetForTests()
    }

    @Test
    fun everyStripItemSurvivesTheMerge() {
        val merged = ExpandedSuperset.merge(strip, listOf("新八", "行吧"))
        assertEquals(listOf("行吧", "星爸", "辛巴", "新八", "😊"), merged.map { it.text })
    }

    @Test
    fun continuationRowsAreDeduplicatedAgainstTheStrip() {
        val merged = ExpandedSuperset.merge(strip, listOf("星爸", "新八", "新八"))
        assertEquals(listOf("行吧", "星爸", "辛巴", "新八", "😊"), merged.map { it.text })
        assertEquals(1, merged.count { it.text == "星爸" })
    }

    @Test
    fun emojiStaysAtTheTailAfterContinuationRows() {
        val merged = ExpandedSuperset.merge(strip, listOf("新八", "😀"))
        assertEquals("😊", merged.last().text)
        assertTrue(merged.last().isEmoji)
        assertEquals(listOf("行吧", "星爸", "辛巴", "新八"), merged.dropLast(2).map { it.text })
    }

    @Test
    fun continuationRowsUseThePseudoIndexAndPrefixLayer() {
        val merged = ExpandedSuperset.merge(strip, listOf("新八"))
        val extra = merged.first { it.text == "新八" }
        assertEquals(ExpandedSuperset.CONTINUATION_INDEX, extra.index)
        assertEquals(Layer.PREFIX, extra.layer)
    }

    @Test
    fun pageCountMatchesTheRenderedRows() {
        ExpandedPageState.publishItemsPerPage(4)
        ExpandedPageState.publishTotalItems(9)
        assertEquals(3, ExpandedSuperset.pageCount(9))
        assertEquals(1, ExpandedSuperset.pageCount(0))
        assertEquals(1, ExpandedSuperset.pageCount(4))
    }

    @Test
    fun emojiDetectionCoversSymbolsButNotChinese() {
        assertTrue(ExpandedSuperset.isEmojiText("😀"))
        assertTrue(ExpandedSuperset.isEmojiText("❤"))
        assertFalse(ExpandedSuperset.isEmojiText("行吧"))
        assertFalse(ExpandedSuperset.isEmojiText("abc"))
        assertFalse(ExpandedSuperset.isEmojiText(""))
    }

    @Test
    fun emptyInputsProduceAnEmptyMerge() {
        assertTrue(ExpandedSuperset.merge(emptyList(), emptyList()).isEmpty())
    }
}
