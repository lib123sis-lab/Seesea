/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.expanded

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * D3: the dropdown starts where the strip stopped, and the "1/N" label counts grid pages
 * (`columns × visible rows`) instead of the old fixed 48-item engine page. These tests pin that
 * contract with the numbers from the device report: strip shows four chips of `xian`, total 42,
 * grid is three columns wide.
 */
class ExpandedPagingOffsetTest {

    private val columns = CandidateGrid.PORTRAIT_COLUMNS

    @Before
    fun setUp() {
        ExpandedPageState.resetForTests()
    }

    @After
    fun tearDown() {
        // Leave the singleton at its product default for the next test class.
        ExpandedPageState.resetForTests()
    }

    @Test
    fun stripOfFourMeansTheGridStartsAtTheFifthCandidate() {
        val ranked = (1..42).map { "c$it" }
        val start = ExpandedDedup.startOffset(stripVisibleCount = 4, total = ranked.size)

        assertEquals(4, start)
        val gridItems = ranked.drop(start)
        assertEquals(38, gridItems.size)
        assertEquals("c5", gridItems.first())
        assertEquals("c42", gridItems.last())
    }

    @Test
    fun pageCountUsesTheMeasuredGridPageSize() {
        // 2 columns × 2 rows = 4 cells per page: 42 candidates need 11 pages, not ceil(42/48)=1.
        ExpandedPageState.publishItemsPerPage(4)
        assertEquals(11, ExpandedPageState.pageCount(42))
        assertEquals(11, ExpandedPageState.pageCount(total = 42))
    }

    @Test
    fun pageCountFallsBackToThreeColumnsTimesFourRowsBeforeMeasurement() {
        // Nothing published yet: the label must still be sane (3 × 4 = 12 cells per page).
        assertEquals(ExpandedPageState.FALLBACK_ITEMS_PER_PAGE, ExpandedPageState.itemsPerPage())
        assertEquals(4, ExpandedPageState.pageCount(42))
        assertEquals(1, ExpandedPageState.pageCount(12))
        assertEquals(2, ExpandedPageState.pageCount(13))
    }

    @Test
    fun publishedPageSizeMustBePositive() {
        ExpandedPageState.publishItemsPerPage(0)
        assertEquals(ExpandedPageState.FALLBACK_ITEMS_PER_PAGE, ExpandedPageState.itemsPerPage())
        ExpandedPageState.publishItemsPerPage(-2)
        assertEquals(ExpandedPageState.FALLBACK_ITEMS_PER_PAGE, ExpandedPageState.itemsPerPage())
        ExpandedPageState.publishItemsPerPage(6)
        assertEquals(6, ExpandedPageState.itemsPerPage())
    }

    @Test
    fun emptyCandidateListStillReportsOnePage() {
        ExpandedPageState.publishItemsPerPage(4)
        assertEquals(1, ExpandedPageState.pageCount(0))
        assertEquals(1, ExpandedPageState.pageCount(-9))
    }

    @Test
    fun lastPageHoldsTheRemainderCells() {
        ExpandedPageState.publishItemsPerPage(columns * 2)
        assertEquals(3, ExpandedPageState.pageCount(17))
        assertEquals(2, CandidateGrid.pageOf(position = 16, columns = columns, rowsPerPage = 2))
        assertEquals(1, CandidateGrid.pageOf(position = 8, columns = columns, rowsPerPage = 2))
    }

    @Test
    fun gridPageOfMatchesTheLabelDenominator() {
        // Three columns, four visible rows => twelve cells per page, the same stride the window uses
        // to scroll and to publish `CandidatePageState.page`.
        ExpandedPageState.publishItemsPerPage(columns * 4)
        assertEquals(12, ExpandedPageState.itemsPerPage())
        assertEquals(4, ExpandedPageState.pageCount(42))
        assertEquals(0, CandidateGrid.pageOf(position = 11, columns = columns, rowsPerPage = 4))
        assertEquals(1, CandidateGrid.pageOf(position = 12, columns = columns, rowsPerPage = 4))
    }
}
