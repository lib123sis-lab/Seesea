/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.expanded

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.fcitx.fcitx5.android.input.candidates.LatinCandidates

/**
 * D3: the dropdown used to repaint the strip snapshot from index 0, so opening it showed exactly
 * the four chips already visible. These tests pin the two rules that keep it distinct — start after
 * the chips the strip rendered, and never repeat one — plus the latin/Chinese separation rule that
 * kept `hangzhou`/`hang`/`han` between hanzi in a Chinese composition.
 */
class ExpandedDedupTest {

    @Test
    fun exactGeneratedLearnedAndNativeAlternativesKeepTheirActionsOutsideTheStrip() {
        for (start in listOf(-104_000, -105_000, -105_100, -105_200)) {
            for (id in start - 7..start) assertEquals(id, ExpandedDedup.pinnedIndex(3, id))
            assertEquals(-100_003, ExpandedDedup.pinnedIndex(3, start - 8))
        }
        // A segment action must never masquerade as a whole sentence.
        assertEquals(-100_003, ExpandedDedup.pinnedIndex(3, -105_300))
        assertEquals(-100_003, ExpandedDedup.pinnedIndex(3, -106_000))
    }

    @Test
    fun startOffsetSkipsTheChipsTheStripAlreadyShows() {
        // `xian` 1/42 with four chips on the strip: the grid must begin at the fifth candidate.
        assertEquals(4, ExpandedDedup.startOffset(stripVisibleCount = 4, total = 42))
        assertEquals(0, ExpandedDedup.startOffset(stripVisibleCount = 0, total = 42))
    }

    @Test
    fun startOffsetNeverPointsPastTheCandidateList() {
        // A stale, larger strip count must clamp instead of producing an empty first page.
        assertEquals(42, ExpandedDedup.startOffset(stripVisibleCount = 99, total = 42))
        assertEquals(0, ExpandedDedup.startOffset(stripVisibleCount = -3, total = 42))
        assertEquals(0, ExpandedDedup.startOffset(stripVisibleCount = 4, total = -1))
        // Everything is already on the strip: the offset equals the total, so the caller knows the
        // paged list has nothing new and falls back to mirroring the snapshot.
        assertEquals(4, ExpandedDedup.startOffset(stripVisibleCount = 4, total = 4))
    }

    @Test
    fun dropShownPairsRemovesExactlyTheStripChips() {
        val ranked = listOf("县" to 0, "项" to 1, "想" to 2, "😊" to 3, "先" to 4, "现" to 5)
        val remaining = ExpandedDedup.dropShownPairs(ranked, setOf("县", "项", "想", "😊"))

        assertEquals(listOf("先" to 4, "现" to 5), remaining)
    }

    @Test
    fun dropShownPairsKeepsEverythingWhenTheStripIsEmpty() {
        val ranked = listOf("县" to 0, "项" to 1)
        assertEquals(ranked, ExpandedDedup.dropShownPairs(ranked, emptySet()))
        assertEquals(emptyList<Pair<String, Int>>(), ExpandedDedup.dropShownPairs(emptyList(), setOf("县")))
    }

    @Test
    fun isPureLatinOnlyForAsciiWords() {
        assertTrue(ExpandedDedup.isPureLatin("hangzhou"))
        assertTrue(ExpandedDedup.isPureLatin("hang"))
        assertTrue(ExpandedDedup.isPureLatin("Han"))
        assertFalse(ExpandedDedup.isPureLatin("县"))
        assertFalse(ExpandedDedup.isPureLatin("hang州"))
        assertFalse(ExpandedDedup.isPureLatin("123"))
        assertFalse(ExpandedDedup.isPureLatin(""))
        assertFalse(ExpandedDedup.isPureLatin("😊"))
    }

    @Test
    fun hasCjkDetectsHanKanaAndHangul() {
        assertTrue(ExpandedDedup.hasCjk("县"))
        assertTrue(ExpandedDedup.hasCjk("アイ"))
        assertTrue(ExpandedDedup.hasCjk("한"))
        assertTrue(ExpandedDedup.hasCjk("xian县"))
        assertFalse(ExpandedDedup.hasCjk("hangzhou"))
        assertFalse(ExpandedDedup.hasCjk("😊"))
        assertFalse(ExpandedDedup.hasCjk(""))
    }

    @Test
    fun dropLatinWhenChinesePairsDropsTheEnglishSpill() {
        val page = listOf("县" to 0, "项" to 1, "hangzhou" to 2, "想" to 3, "hang" to 4, "han" to 5)
        val filtered = ExpandedDedup.dropLatinWhenChinesePairs(page)

        assertEquals(listOf("县" to 0, "项" to 1, "想" to 3), filtered)
    }

    @Test
    fun englishCompositionKeepsItsLatinCandidates() {
        // No CJK in this page: it is an English run, so dropping latin would erase the list.
        val page = listOf("hello" to 0, "world" to 1, "help" to 2)
        assertEquals(page, ExpandedDedup.dropLatinWhenChinesePairs(page))

        val texts = listOf("hello", "world")
        assertEquals(texts, ExpandedDedup.dropLatinWhenChinese(texts))
    }

    @Test
    fun emojiAndPunctuationSurviveTheChineseFilter() {
        val page = listOf("县" to 0, "😊" to 1, "，" to 2, "hang" to 3)
        assertEquals(
            listOf("县" to 0, "😊" to 1, "，" to 2),
            ExpandedDedup.dropLatinWhenChinesePairs(page)
        )
    }

    /**
     * D4-D: the dropdown drops exactly the chips the strip laid out. On the device report the
     * strip showed 输出/书橱/庶出 after committing 候选, so the grid must start at 数出 instead of
     * repeating 候选输出.
     */
    @Test
    fun dropdownDropsExactlyTheChipsTheStripShows() {
        val ranked = listOf(
            "候选输出" to 0,
            "输出" to 1,
            "书橱" to 2,
            "庶出" to 3,
            "数出" to 4,
        )
        val strip = listOf("输出", "书橱", "庶出")

        assertEquals(
            listOf("候选输出" to 0, "数出" to 4),
            ExpandedDedup.dropShownPairs(ranked, strip)
        )
    }

    @Test
    fun dropdownKeepsNegativeNineKeyIndicesWhileDroppingShownTexts() {
        // Nine-key chips are keyboard-local (negative indices); dropping them must not renumber
        // the remaining native indices, or a tap would commit the wrong word.
        val local = listOf("好" to -1, "号" to -2, "浩" to -3)
        assertEquals(
            listOf("浩" to -3),
            ExpandedDedup.dropShownPairs(local, listOf("好", "号"))
        )
    }

    @Test
    fun numericLiteralsAreRecognisedWithTheirSeparators() {
        assertTrue(ExpandedDedup.isNumericLike("9,898"))
        assertTrue(ExpandedDedup.isNumericLike("9898"))
        assertTrue(ExpandedDedup.isNumericLike("3.14"))
        assertTrue(ExpandedDedup.isNumericLike("12,345,678"))
        assertTrue(!ExpandedDedup.isNumericLike("9,898元"))
        assertTrue(!ExpandedDedup.isNumericLike("hangzhou"))
        assertTrue(!ExpandedDedup.isNumericLike(""))
        assertTrue(!ExpandedDedup.isNumericLike(","))
    }

    @Test
    fun chineseCompositionDropsNumericAndLatinSpillFromTheGrid() {
        val chips = listOf(
            "无语" to 0,
            "9,898" to 1,
            "hangzhou" to 2,
            "han" to 3,
            "😊" to 4,
        )
        assertEquals(
            listOf("无语" to 0, "😊" to 4),
            ExpandedDedup.dropCompositionNoisePairs(chips, composing = true)
        )
        // Outside a composition the same list is left alone (English / literal input).
        assertEquals(chips, ExpandedDedup.dropCompositionNoisePairs(chips, composing = false))
        assertEquals(
            listOf("无语", "😊"),
            ExpandedDedup.dropCompositionNoise(listOf("无语", "9,898", "hangzhou", "😊"), true)
        )
    }

    @Test
    fun explicitLatinCandidateSurvivesWhileNativeLatinEchoDoesNot() {
        val candidate = "hello" to LatinCandidates.latinIndex(0)
        val original = listOf("你好" to 0, "hangzhou" to 1, candidate, "9,898" to 2)
        assertEquals(listOf("你好" to 0, candidate), ExpandedDedup.dropCompositionNoisePairs(original, true))
        assertEquals(original, ExpandedDedup.dropCompositionNoisePairs(original, false))
    }

    @Test
    fun pagingPreservesExplicitCandidateIdentityAndRemapsNativeOffsets() {
        assertEquals(LatinCandidates.latinIndex(0), ExpandedDedup.pinnedIndex(3, LatinCandidates.latinIndex(0)))
        assertEquals(-100_903, ExpandedDedup.pinnedIndex(3, -100_903))
        assertEquals(-100_003, ExpandedDedup.pinnedIndex(3, -100_904))
        assertEquals(-115_000, ExpandedDedup.pinnedIndex(3, -115_000))
        assertEquals(-115_051, ExpandedDedup.pinnedIndex(3, -115_051))
        assertEquals(-100_003, ExpandedDedup.pinnedIndex(3, -115_052))
        assertEquals(-100_003, ExpandedDedup.pinnedIndex(3, 2))
        assertEquals(-100_003, ExpandedDedup.pinnedIndex(3, -1))
        assertEquals(-100_003, ExpandedDedup.pinnedIndex(3, null))
    }
}
