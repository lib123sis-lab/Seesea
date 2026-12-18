/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.expanded

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * C: the expanded window renders every list (26-key grid, strip mirror, nine-key local words)
 * through [CandidateGrid]. These tests pin the invariants that the old per-adapter span code broke:
 * uniform one-column cells (a long word may not stretch over the row), emoji at the tail, and a
 * page count derived from the cells actually entering the grid.
 */
class CandidateGridTest {

    /** Rows as the layout manager draws them: `columns` cells per row, last row may be short. */
    private fun rows(cells: List<GridCell>, columns: Int): List<List<GridCell>> =
        cells.chunked(columns)

    @Test
    fun everyCellTakesOneColumnSoTheGridIsUniform() {
        val texts = listOf("你好", "世界", "今天", "天气", "我们", "他们")
        val cells = CandidateGrid.buildGrid(texts, CandidateGrid.PORTRAIT_COLUMNS)

        assertEquals(texts.size, cells.size)
        assertEquals(texts, cells.map { it.text })
        assertEquals((0 until texts.size).toList(), cells.map { it.index })
        cells.forEach { assertEquals(1, it.span) }
        assertEquals(
            listOf(3, 3),
            rows(cells, CandidateGrid.PORTRAIT_COLUMNS).map { it.size },
        )
    }

    @Test
    fun longWordDoesNotOccupyAWholeRow() {
        val texts = listOf("今天天气真不错", "你好")
        val cells = CandidateGrid.buildGrid(texts, CandidateGrid.PORTRAIT_COLUMNS)

        // The four-plus character word shares its row with the next cell instead of spanning it.
        cells.forEach { assertEquals(1, it.span) }
        assertEquals(2, rows(cells, CandidateGrid.PORTRAIT_COLUMNS).single().size)
    }

    @Test
    fun remainderKeepsTheLastRowPartialButDoesNotStretchIt() {
        val texts = listOf("你好", "世界", "今天", "天气", "我们")
        val cells = CandidateGrid.buildGrid(texts, CandidateGrid.PORTRAIT_COLUMNS)

        val lastRow = rows(cells, CandidateGrid.PORTRAIT_COLUMNS).last()
        assertEquals(2, lastRow.size)
        assertEquals(listOf("天气", "我们"), lastRow.map { it.text })
        lastRow.forEach { assertEquals(1, it.span) }
    }

    @Test
    fun completeListsCanWidenCellsToAvoidAnOrphanRow() {
        assertEquals(6, CandidateGrid.terminalColumns(total = 9, preferred = 8))
        assertEquals(7, CandidateGrid.terminalColumns(total = 10, preferred = 8))
        assertEquals(5, CandidateGrid.terminalColumns(total = 13, preferred = 6))
        assertEquals(8, CandidateGrid.terminalColumns(total = 11, preferred = 8))
        assertEquals(8, CandidateGrid.terminalColumns(total = 7, preferred = 8))
        assertEquals(3, CandidateGrid.terminalColumns(total = 7, preferred = 3))
        assertEquals(3, CandidateGrid.terminalColumns(total = 2, preferred = 3))
    }

    @Test
    fun compactTerminalRowsUseAdditionalColumnsOnlyWithinTheMeasuredLimit() {
        assertEquals(4, CandidateGrid.terminalColumns(total = 8, preferred = 3, maximum = 4))
        assertEquals(4, CandidateGrid.terminalColumns(total = 7, preferred = 3, maximum = 5))
        assertEquals(5, CandidateGrid.terminalColumns(total = 5, preferred = 3, maximum = 5))
        assertEquals(3, CandidateGrid.terminalColumns(total = 6, preferred = 3, maximum = 5))
        assertEquals(3, CandidateGrid.terminalColumns(total = 5, preferred = 3, maximum = 4))
    }

    @Test
    fun fourCandidatesFitExactlyOnePage() {
        // 2 columns x 4 visible rows = 8 cells per page; four chips are a single page ("1/1").
        assertEquals(1, CandidateGrid.pageCount(4, columns = 2, rowsPerPage = 4))
        assertEquals(2, CandidateGrid.rowCount(4, 2))
        assertEquals(0, CandidateGrid.pageOf(3, columns = 2, rowsPerPage = 4))
        assertEquals(9, CandidateGrid.rowCount(17, 2))
        assertEquals(2, CandidateGrid.pageCount(17, 2, rowsPerPage = 5))
        assertEquals(1, CandidateGrid.pageCount(17, 2, rowsPerPage = 9))
        // pageOf is zero-based: position 10 sits on row 5, which is the second page of five rows.
        assertEquals(1, CandidateGrid.pageOf(10, columns = 2, rowsPerPage = 5))
        assertEquals(0, CandidateGrid.pageOf(3, columns = 2, rowsPerPage = 5))
        assertEquals(8, CandidateGrid.rowStart(9, 2))
    }

    @Test
    fun emptyListProducesNoCells() {
        assertEquals(emptyList<GridCell>(), CandidateGrid.buildGrid(emptyList(), 2))
    }

    @Test
    fun nonPositiveColumnCountProducesNoCells() {
        assertEquals(emptyList<GridCell>(), CandidateGrid.buildGrid(listOf("你好"), 0))
        assertEquals(emptyList<GridCell>(), CandidateGrid.buildGrid(listOf("你好"), -3))
    }

    @Test
    fun singleColumnGivesEveryCellTheFullRow() {
        val cells = CandidateGrid.buildGrid(listOf("你", "好", "呀"), 1)
        assertEquals(3, cells.size)
        cells.forEach { assertEquals(1, it.span) }
        assertEquals(3, CandidateGrid.rowCount(3, 1))
    }

    @Test
    fun emojiCandidatesMoveToTheLastCellAndKeepTheirEngineIndex() {
        // The 😊 entry is appended after the words by the strip but must not be painted between
        // them in the grid; a lone emoji is still the last cell.
        val texts = listOf("县", "项", "😊", "想")
        val cells = CandidateGrid.buildGrid(texts, CandidateGrid.PORTRAIT_COLUMNS)

        assertEquals(listOf("县", "项", "想", "😊"), cells.map { it.text })
        // The index still points at the original list position, which is what selection uses.
        assertEquals(listOf(0, 1, 3, 2), cells.map { it.index })
        assertEquals("😊", cells.last().text)
        assertEquals(4, cells.size)
        cells.forEach { assertEquals(1, it.span) }
    }

    @Test
    fun singleEmojiEntryIsPlacedAfterTheWordCells() {
        val cells = CandidateGrid.buildGrid(listOf("😊"), CandidateGrid.PORTRAIT_COLUMNS)
        assertEquals(1, cells.size)
        assertEquals("😊", cells.single().text)
        assertEquals(0, cells.single().index)
    }

    @Test
    fun emojiDetectionOnlyAcceptsEmojiCodePoints() {
        assertTrue(CandidateGrid.isEmoji("😊"))
        assertTrue(CandidateGrid.isEmoji("👍"))
        assertTrue(CandidateGrid.isEmoji("❤️"))
        assertTrue(!CandidateGrid.isEmoji("你"))
        assertTrue(!CandidateGrid.isEmoji("hangzhou"))
        assertTrue(!CandidateGrid.isEmoji("123"))
        assertTrue(!CandidateGrid.isEmoji(""))
    }
}
