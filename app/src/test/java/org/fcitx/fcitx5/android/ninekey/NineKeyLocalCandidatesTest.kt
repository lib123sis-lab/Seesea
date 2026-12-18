/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The expanded grid shows the strip page plus the deep prefix suggestions, without duplicates and
 * with the strip page keeping its ranking.
 */
class NineKeyLocalCandidatesTest {

    @Before
    fun reset() {
        NineKeyLocalCandidates.clear()
        NineKeyLocalCandidates.setExpandedExtra(emptyList())
    }

    @Test
    fun expandedTextsKeepStripOrderAndAppendExtras() {
        NineKeyLocalCandidates.update(listOf("不能", "不猛")) {}
        NineKeyLocalCandidates.setExpandedExtra(listOf("不猛", "不萌", "不能不"))
        assertEquals(
            listOf("不能", "不猛", "不萌", "不能不"),
            NineKeyLocalCandidates.expandedTexts()
        )
    }

    @Test
    fun expandedTextsWithoutExtrasEqualStripPage() {
        NineKeyLocalCandidates.update(listOf("不能"), {})
        NineKeyLocalCandidates.setExpandedExtra(emptyList())
        assertEquals(listOf("不能"), NineKeyLocalCandidates.expandedTexts())
    }

    @Test
    fun predictionPageIsFlaggedAndClearedByLocalRun() {
        NineKeyLocalCandidates.updateWithPrediction(listOf("你好")) {}
        assertTrue(NineKeyLocalCandidates.isPredictionPage())
        NineKeyLocalCandidates.update(listOf("不能")) {}
        assertFalse(NineKeyLocalCandidates.isPredictionPage())
        NineKeyLocalCandidates.clear()
        assertFalse(NineKeyLocalCandidates.isPredictionPage())
    }

    @Test
    fun clearDropsExtrasAsWell() {
        NineKeyLocalCandidates.update(listOf("不能"), {})
        NineKeyLocalCandidates.setExpandedExtra(listOf("不萌"))
        NineKeyLocalCandidates.clear()
        NineKeyLocalCandidates.setExpandedExtra(emptyList())
        assertTrue(NineKeyLocalCandidates.expandedTexts().isEmpty())
    }

    @Test
    fun unknownChipTextStillReachesTheCommitHandler() {
        val committed = ArrayList<String>()
        NineKeyLocalCandidates.update(listOf("不能"), { committed += it })
        // A chip whose label predates a reorder/publish must not silently drop the tap.
        assertTrue(NineKeyLocalCandidates.commit("不能自已"))
        assertEquals(listOf("不能自已"), committed)
    }

    @Test
    fun hasLocalChipsCoversWordsPlaceholderAndLiteralFallback() {
        NineKeyLocalCandidates.clear()
        assertFalse(NineKeyLocalCandidates.hasLocalChips())
        NineKeyLocalCandidates.update(listOf("不能"), {})
        assertTrue(NineKeyLocalCandidates.hasLocalChips())
        NineKeyLocalCandidates.clear()
        NineKeyLocalCandidates.setPlaceholder("62")
        assertTrue(NineKeyLocalCandidates.hasLocalChips())
        NineKeyLocalCandidates.clear()
        NineKeyLocalCandidates.setLiteralFallback("kkk", "原样上屏：kkk")
        assertTrue(NineKeyLocalCandidates.hasLocalChips())
    }
}
