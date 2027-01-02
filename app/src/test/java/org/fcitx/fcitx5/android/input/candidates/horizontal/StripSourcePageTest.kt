// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.CandidateMerge
import org.fcitx.fcitx5.android.input.candidates.MergedCandidates
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class StripSourcePageTest {
    @Test fun removingLocalCommitKeepsOtherLocalTicketsAndEngineOffsets() {
        val original = CandidateMerge.merge(
            listOf("学习", "学期"), arrayOf("学习", "学起", "雪"), intArrayOf(5, 19, 61), 80
        )
        val page = original.withoutCommittedWord("学习")
        assertArrayEquals(arrayOf("学期", "学起", "雪"), page.texts)
        assertArrayEquals(intArrayOf(-2, 19, 61), page.nativeIndices)
        assertEquals(80, page.total)
        assertArrayEquals(intArrayOf(-1, -2, 19, 61), original.nativeIndices)
        assertEquals(81, original.total)
    }

    @Test fun repeatedLabelsDropOnlyExactCommitsAndKeepAnUnseenTail() {
        val original = MergedCandidates(
            arrayOf("学", "學", "学", "学习"), intArrayOf(4, 9, 12, 30), 9
        )
        val page = original.withoutCommittedWord("学")
        assertArrayEquals(arrayOf("學", "学习"), page.texts)
        assertArrayEquals(intArrayOf(9, 30), page.nativeIndices)
        assertEquals(7, page.total)
        assertSame(original, original.withoutCommittedWord(null))
        assertSame(original, original.withoutCommittedWord("雪"))
    }

    @Test fun removingLastVisibleChoiceDoesNotConsumeLaterEnginePages() {
        val page = MergedCandidates(arrayOf("选"), intArrayOf(2), 6).withoutCommittedWord("选")
        assertTrue(page.texts.isEmpty())
        assertTrue(page.nativeIndices.isEmpty())
        assertEquals(5, page.total)
    }
}
