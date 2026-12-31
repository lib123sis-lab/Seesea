// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.expanded

import org.fcitx.fcitx5.android.input.bar.CandidateEmoji
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class EmptyGridPickerTest {
    private val picker = "😊" to CandidateEmoji.ENTRY_INDEX
    private val learned = listOf(">" to -1, "大于号" to -2, picker)

    private fun project(
        items: List<Pair<String, Int>> = learned,
        shown: Set<String> = items.map { it.first }.toSet(),
        digits: String? = "3298426",
        extras: List<Pair<String, Int>> = emptyList(),
    ) = ExpandedDedup.emptyGridPicker(
        items, shown, digits, ExpandedDedup.dropShownPairs(items + extras, shown)
    )

    @Test fun allFitAndOnlyThePickerChangesSurface() {
        val before = learned.toList()
        val shown = learned.map { it.first }.toSet()
        assertEquals(emptyList<Pair<String, Int>>(), ExpandedDedup.dropShownPairs(learned, shown))
        val moved = project()
        assertSame(picker, moved)
        val top = learned.filterNot { it === moved }
        assertEquals(listOf(">" to -1, "大于号" to -2), top)
        assertEquals(before, learned)
        assertEquals(before, top + listOf(requireNotNull(moved)))
    }

    @Test fun recentGlyphAndOtherOrderKeepTheRealTicket() {
        val recent = "👨‍👩‍👧" to CandidateEmoji.ENTRY_INDEX
        assertSame(recent, project(listOf("等号" to -1, "=" to -2, recent), digits = "3364426"))
        assertSame(picker, project(listOf(learned[1], learned[0], picker)))
    }

    @Test fun genuineOverflowAndLaterMatchesWinWithoutMovingAnything() {
        val top = setOf(">", "大于号")
        assertNull(project(shown = top))
        assertEquals(listOf(picker), ExpandedDedup.dropShownPairs(learned, top))
        assertNull(project(shown = setOf("大于号", "😊")))
        assertNull(project(extras = listOf("大禹号" to -4)))
    }

    @Test fun noSyntheticOrReassignedCandidates() {
        assertNull(project(digits = null))
        assertNull(project(digits = ""))
        assertNull(project(items = learned.take(2)))
        assertNull(project(items = listOf(learned.first(), picker)))
        assertNull(project(items = learned.take(2) + ("😊" to -900)))
        assertNull(project(items = listOf(picker, learned[0], learned[1])))
        assertNull(project(items = listOf(learned.first(), learned.first(), picker)))
    }
}
