/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.expanded

import org.junit.Assert.assertEquals
import org.junit.Test

class MeasuredCandidateGridTest {
    @Test fun portraitRowsFitWithAndWithoutReadingColumn() {
        fun rows(width: Int, vararg lengths: Int): List<Int> {
            val spans = lengths.map { CandidateGrid.packedSpan(it * 23 + 7, width, CandidateGrid.WORD_UNITS) }
            return CandidateGrid.rowStarts(spans, CandidateGrid.WORD_UNITS)
        }
        assertEquals(listOf(0, 3), rows(272, 3, 3, 3, 3))
        assertEquals(listOf(0, 4), rows(272, 2, 2, 2, 2, 2))
        assertEquals(listOf(0, 2), rows(272, 5, 5, 5))
        assertEquals(listOf(0, 2), rows(216, 3, 3, 3))
        assertEquals(listOf(0, 2), rows(216, 4, 2, 4))
        assertEquals(listOf(0, 4), rows(216, 1, 1, 1, 1, 1))
    }

    @Test fun wholeWordsWrapBeforeOverflowWithoutBackfilling() {
        val widths = listOf(150, 101, 80, 480, 23)
        val spans = widths.map { CandidateGrid.wordSpan(it, 300, 3) }
        assertEquals(listOf(2, 2, 1, 3, 1), spans)
        assertEquals(listOf(0, 1, 3, 4), CandidateGrid.rowStarts(spans, 3))
    }

    @Test fun pageCountUsesMeasuredRowsAndResetsOnNewList() {
        try {
            ExpandedPageState.publishItemsPerPage(6)
            ExpandedPageState.publishTotalItems(5)
            ExpandedPageState.publishRowCount(5, 4, 2)
            assertEquals(2, ExpandedPageState.pageCount())
            ExpandedPageState.publishTotalItems(5)
            assertEquals(1, ExpandedPageState.pageCount())
        } finally {
            ExpandedPageState.resetForTests()
        }
    }

    @Test fun incompleteLayoutAndRoundingAreConservative() {
        assertEquals(1, CandidateGrid.wordSpan(100, 301, 3))
        assertEquals(2, CandidateGrid.wordSpan(101, 301, 3))
        assertEquals(3, CandidateGrid.wordSpan(201, 301, 3))
        assertEquals(1, CandidateGrid.wordSpan(300, 0, 3))
        assertEquals(emptyList<Int>(), CandidateGrid.rowStarts(emptyList(), 3))
    }
}
