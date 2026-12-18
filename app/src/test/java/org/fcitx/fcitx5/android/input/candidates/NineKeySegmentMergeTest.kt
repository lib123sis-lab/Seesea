/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * E2: adjacent-fragment merge kernel. The tests pin the additive contract — merged candidates are
 * extra strings in sentence order, the caller's pieces are untouched, and nothing can flood the
 * strip or crash on malformed input.
 */
class NineKeySegmentMergeTest {

    @Test
    fun adjacentFragmentsMergeIntoOneLongerCandidate() {
        val out = NineKeySegmentMerge.merge(listOf("真的", "好", "用", "了", "吗"))
        // 「真的好」is the only window spanning three Chinese characters; the two-character
        // windows (好用/用了/了吗) are deliberately rejected.
        assertEquals(listOf("真的好"), out)
    }

    @Test
    fun everyQualifyingWindowIsEmittedInInputOrder() {
        val out = NineKeySegmentMerge.merge(listOf("今天", "天气", "真好", "不错"))
        assertEquals(listOf("今天天气", "天气真好", "真好不错"), out)
    }

    @Test
    fun windowThreeMergesTriples() {
        val out = NineKeySegmentMerge.merge(listOf("真的", "好", "用", "啊"), window = 3)
        assertEquals(listOf("真的好用", "好用啊"), out)
    }

    @Test
    fun overlappingWindowsAreDedupedButKeepFirstPosition() {
        val out = NineKeySegmentMerge.merge(listOf("真的", "好", "真的", "好"))
        // Start 0 and start 2 both produce 「真的好」; the second occurrence is dropped.
        assertEquals(listOf("真的好", "好真的"), out)
    }

    @Test
    fun outputIsCappedAtThree() {
        val out = NineKeySegmentMerge.merge(
            listOf("今天", "天气", "真好", "不错", "开心", "快乐"),
        )
        assertEquals(3, out.size)
        assertEquals(listOf("今天天气", "天气真好", "真好不错"), out)
        assertEquals(3, NineKeySegmentMerge.MAX_MERGED)
    }

    @Test
    fun originalPiecesAreNeitherMutatedNorReplaced() {
        val pieces = listOf("真的", "好", "用")
        val snapshot = pieces.toList()

        val out = NineKeySegmentMerge.merge(pieces)

        // Pure function: the caller's list still holds every original, in its original order.
        assertEquals(snapshot, pieces)
        // The result only describes additions; it never returns the originals as replacements.
        assertFalse(out.contains("真的"))
        assertFalse(out.contains("好"))
        assertFalse(out.contains("用"))
    }

    @Test
    fun emptyAndSinglePieceProduceNothing() {
        assertTrue(NineKeySegmentMerge.merge(emptyList()).isEmpty())
        assertTrue(NineKeySegmentMerge.merge(listOf("真的")).isEmpty())
    }

    @Test
    fun allBlankPiecesProduceNothing() {
        assertTrue(NineKeySegmentMerge.merge(listOf("", " ", "\t", "　")).isEmpty())
    }

    @Test
    fun punctuationDisablesEveryWindowItTouches() {
        assertTrue(NineKeySegmentMerge.merge(listOf("真的", "，", "好用")).isEmpty())
        assertTrue(
            NineKeySegmentMerge.merge(listOf("真的", "，", "好用"), window = 3).isEmpty(),
        )
        assertTrue(NineKeySegmentMerge.merge(listOf("真的！", "好用")).isEmpty())
    }

    @Test
    fun nonChinesePiecesAreNeverMerged() {
        assertTrue(NineKeySegmentMerge.merge(listOf("abc", "好用")).isEmpty())
        assertTrue(NineKeySegmentMerge.merge(listOf("真的", "2号")).isEmpty())
    }

    @Test
    fun identicalFragmentsCollapseToOneCandidate() {
        val out = NineKeySegmentMerge.merge(listOf("真的", "真的", "真的"))
        // Both windows spell 「真的真的」; the duplicate is removed.
        assertEquals(listOf("真的真的"), out)
    }

    @Test
    fun mergedTextEqualToAnExistingPieceIsSkipped() {
        val out = NineKeySegmentMerge.merge(listOf("真的", "好", "真的好", "啊"))
        // start 0 would re-add the piece already on the strip; the other windows are still new.
        assertEquals(listOf("好真的好", "真的好啊"), out)
        assertFalse(out.contains("真的好"))
    }

    @Test
    fun windowBelowTwoIsANoOp() {
        val pieces = listOf("真的", "好", "用")
        assertTrue(NineKeySegmentMerge.merge(pieces, window = 1).isEmpty())
        assertTrue(NineKeySegmentMerge.merge(pieces, window = 0).isEmpty())
        assertTrue(NineKeySegmentMerge.merge(pieces, window = -3).isEmpty())
    }

    @Test
    fun windowLongerThanInputProducesNothing() {
        assertTrue(NineKeySegmentMerge.merge(listOf("真的", "好", "用"), window = 4).isEmpty())
    }

    @Test
    fun surroundingWhitespaceIsTrimmedBeforeMerging() {
        val out = NineKeySegmentMerge.merge(listOf(" 真的 ", "好"))
        assertEquals(listOf("真的好"), out)
    }

    @Test
    fun twoSingleCharactersAreTooShortButThreeAreEnough() {
        assertTrue(NineKeySegmentMerge.merge(listOf("真", "的", "好")).isEmpty())
        assertEquals(
            listOf("真的好"),
            NineKeySegmentMerge.merge(listOf("真", "的", "好"), window = 3),
        )
    }

    @Test
    fun pieceAwareMergeKeepsReadings() {
        val out = NineKeySegmentMerge.mergePieces(
            listOf(
                NineKeySegmentMerge.Piece(listOf("zhen", "de"), "真的"),
                NineKeySegmentMerge.Piece(emptyList(), "好"),
            ),
        )
        assertEquals(1, out.size)
        assertEquals("真的好", out.single().text)
        assertEquals(listOf("zhen", "de"), out.single().syllables)
    }
}
