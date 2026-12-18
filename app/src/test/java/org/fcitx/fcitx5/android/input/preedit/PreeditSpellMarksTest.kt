/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.preedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM coverage for [PreeditSpellMarks] — the range arithmetic behind inline spell marks.
 * Rendering itself is a [android.widget.TextView] + [android.text.SpannableString] path and is
 * verified on device; everything that can be decided without Android lives here.
 */
class PreeditSpellMarksTest {

    @Test
    fun keepsRangeThatFitsTheText() {
        assertEquals(listOf(2..4), PreeditSpellMarks.clampRanges(10, listOf(2..4)))
    }

    @Test
    fun truncatesRangeThatRunsPastTheEnd() {
        // "shuchu" loses its tail when the user commits: 5 chars left, old range still covers 3..9.
        assertEquals(listOf(3..4), PreeditSpellMarks.clampRanges(5, listOf(3..9)))
    }

    @Test
    fun dropsRangeThatStartsAfterTheText() {
        assertEquals(emptyList<IntRange>(), PreeditSpellMarks.clampRanges(5, listOf(6..8)))
    }

    @Test
    fun dropsEverythingForEmptyText() {
        assertEquals(emptyList<IntRange>(), PreeditSpellMarks.clampRanges(0, listOf(0..1)))
        assertEquals(emptyList<IntRange>(), PreeditSpellMarks.clampRanges(-3, listOf(0..1)))
    }

    @Test
    fun emptyRangeListStaysEmpty() {
        assertEquals(emptyList<IntRange>(), PreeditSpellMarks.clampRanges(12, emptyList()))
    }

    @Test
    fun clampsDirtyIntMaxBoundaries() {
        assertEquals(listOf(1..3), PreeditSpellMarks.clampRanges(4, listOf(1..Int.MAX_VALUE)))
        assertEquals(listOf(0..0), PreeditSpellMarks.clampRanges(1, listOf(Int.MIN_VALUE..Int.MAX_VALUE)))
    }

    @Test
    fun mergesOverlappingRanges() {
        assertEquals(listOf(2..7), PreeditSpellMarks.clampRanges(10, listOf(2..5, 4..7)))
    }

    @Test
    fun mergesAdjacentRanges() {
        assertEquals(listOf(1..4), PreeditSpellMarks.clampRanges(10, listOf(1..2, 3..4)))
    }

    @Test
    fun keepsSeparatedRangesApartAndSorted() {
        assertEquals(listOf(1..1, 5..6), PreeditSpellMarks.clampRanges(10, listOf(5..6, 1..1)))
    }

    @Test
    fun reversedRangeIsDropped() {
        assertEquals(emptyList<IntRange>(), PreeditSpellMarks.clampRanges(10, listOf(4..2)))
    }

    @Test
    fun spanRangesSkipInvalidLengths() {
        val ranges = PreeditSpellMarks.rangesOf(
            listOf(
                PreeditSpellMarks.Span(2, 3),
                PreeditSpellMarks.Span(0, 0),
                PreeditSpellMarks.Span(-1, 2),
                PreeditSpellMarks.Span(7, -4),
            )
        )
        assertEquals(listOf(2..4), ranges)
    }

    @Test
    fun staleRangeFromLongerTextNeverEscapesTheClamp() {
        val ranges = PreeditSpellMarks.clampRanges(6, listOf(0..9))
        assertEquals(listOf(0..5), ranges)
        assertTrue(ranges.all { it.last < 6 })
    }
}
