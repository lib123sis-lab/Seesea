// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.input.candidates.NineKeySegmenter.Segmentation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NineKeySplitChoicesTest {
    private fun split(value: String) = Segmentation(value.split(' '), 1.0)

    @Test fun aTapAffectsRecallButKeepsThePreviewFallbackAndRawIndices() {
        val splits = listOf(split("ge ge"), split("he he"), split("ge he"))
        val recall = NineKeySplitChoices.Recall(splits, 1, splits[2])
        assertEquals(listOf(splits[2], splits[1], splits[0]), recall.splits)
        assertEquals(splits[1], recall.fallback)
        val rows = NineKeySplitChoices.Column(splits, recall.picked, "he")
            .rows(4, recall.picked, { if (it == "hh") 4 else 1 }, { it == "hh" })
        assertEquals(listOf(2, 1, 0), rows.map { it.rawIndex })
        assertEquals(listOf(false, true, false), rows.map { it.locked })
    }

    @Test fun stalePickDoesNotReplaceLastValidSelection() {
        val splits = listOf(split("du"), split("fu"))
        val recall = NineKeySplitChoices.Recall(splits, 9, split("da"))
        assertNull(recall.picked)
        assertEquals(splits.reversed(), recall.splits)
        assertEquals(splits, NineKeySplitChoices.Recall(splits, -1, null).splits)
        assertNull(NineKeySplitChoices.Recall(emptyList(), 1, splits[0]).fallback)
    }

    @Test fun duplicateVisiblePrefixesCollapseBeforeReadingAndCountFilters() {
        val splits = listOf(split("bu zhi dao"), split("bu zhi dan"), split("pu zhi dao"), split("bu zi"))
        val counted = mutableListOf<String>()
        val rows = NineKeySplitChoices.Column(splits, null, "bu")
            .rows(8, null, { counted.add(it); 3 }, { false })
        assertEquals(listOf("bu zi", "bu zhi dao"), rows.map { it.text })
        assertEquals(listOf("bzd", "bz"), counted)
    }

    @Test fun longRunsCountOnlyTheFirstRowAndActiveTailStillWins() {
        val splits = listOf(split("bu zhi dao"), split("bu zhi dan"), split("pu zhi dao"))
        val counted = mutableListOf<String>()
        val rows = NineKeySplitChoices.Column(splits, splits[1], null)
            .rows(9, splits[1], { counted.add(it); 1 }, { false })
        assertEquals(1, rows.single().rawIndex)
        assertEquals(listOf("bzd"), counted)
    }
}
