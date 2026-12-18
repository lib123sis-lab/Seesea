/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.expanded

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/**
 * D4-C: the "1/N" denominator counts the items that really entered the grid, not the engine's
 * whole-run total.
 *
 * Device report: a two-column dropdown holding seven chips showed "1/90" (and 1/42 elsewhere)
 * because the label divided the engine total by the old fixed 48-item page. The window now
 * publishes the rendered item count through [ExpandedPageState]; the label reads the same source,
 * so trailing blank pages cannot be promised.
 */
class ExpandedPageTrimTest {

    @Before
    fun setUp() {
        ExpandedPageState.resetForTests()
    }

    @After
    fun tearDown() {
        ExpandedPageState.resetForTests()
    }

    @Test
    fun sevenItemsInATwoColumnGridFitOnePage() {
        // Two columns × four visible rows = eight cells; seven chips fill one page.
        ExpandedPageState.publishItemsPerPage(8)
        ExpandedPageState.publishTotalItems(7)
        assertEquals(1, ExpandedPageState.pageCount())
    }

    @Test
    fun nineItemsNeedASecondPage() {
        ExpandedPageState.publishItemsPerPage(8)
        ExpandedPageState.publishTotalItems(9)
        assertEquals(2, ExpandedPageState.pageCount())
    }

    @Test
    fun theEngineTotalIsIgnoredWhenTheGridHoldsFewItems() {
        // The device bug: engine says 90, the grid renders 7. "1/90" must not come back.
        ExpandedPageState.publishItemsPerPage(8)
        ExpandedPageState.publishTotalItems(7)
        assertEquals(1, ExpandedPageState.pageCount())
        assertEquals(7, ExpandedPageState.totalItems())
    }

    @Test
    fun emptyGridStillReportsOnePage() {
        ExpandedPageState.publishItemsPerPage(8)
        ExpandedPageState.publishTotalItems(0)
        assertEquals(0, ExpandedPageState.totalItems())
        assertEquals(1, ExpandedPageState.pageCount())
        // A single page still reports 1/1 so the label matches the grid.
        assertEquals("1/1", org.fcitx.fcitx5.android.input.candidates.CandidateSyllableText.pageLabel(1, 1))
    }

    @Test
    fun itemsPerPageFollowsTheAttachedGridSize() {
        ExpandedPageState.publishItemsPerPage(4)
        ExpandedPageState.publishTotalItems(9)
        assertEquals(3, ExpandedPageState.pageCount())

        // Rotating to a wider/short grid re-publishes the size; the label follows.
        ExpandedPageState.publishItemsPerPage(6)
        assertEquals(2, ExpandedPageState.pageCount())
    }

    @Test
    fun pageCountOfAnExplicitTotalKeepsWorking() {
        ExpandedPageState.publishItemsPerPage(8)
        assertEquals(3, ExpandedPageState.pageCount(17))
        assertEquals(4, ExpandedPageState.pageCount(32))
        assertEquals(1, ExpandedPageState.pageCount(0))
    }

    @Test
    fun fourCandidatesAreExactlyOnePage() {
        // C: 2 columns x 4 visible rows = 8 cells per page. `ma` only has four chips, so the
        // label must read 1/1 instead of the engine's 1/42.
        ExpandedPageState.publishItemsPerPage(8)
        ExpandedPageState.publishTotalItems(4)
        assertEquals(1, ExpandedPageState.pageCount())
        ExpandedPageState.publishItemsPerPage(4)
        assertEquals(1, ExpandedPageState.pageCount())
        ExpandedPageState.publishTotalItems(9)
        assertEquals(3, ExpandedPageState.pageCount())
    }

    @Test
    fun resetRestoresTheFallbackAndClearsThePublishedTotal() {
        ExpandedPageState.publishItemsPerPage(3)
        ExpandedPageState.publishTotalItems(11)
        ExpandedPageState.resetForTests()

        assertEquals(ExpandedPageState.FALLBACK_ITEMS_PER_PAGE, ExpandedPageState.itemsPerPage())
        assertEquals(0, ExpandedPageState.totalItems())
        assertEquals(1, ExpandedPageState.pageCount())
    }
}
