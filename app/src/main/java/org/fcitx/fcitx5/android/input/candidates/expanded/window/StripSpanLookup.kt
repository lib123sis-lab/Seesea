/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.candidates.expanded.window

import androidx.recyclerview.widget.GridLayoutManager
import org.fcitx.fcitx5.android.input.candidates.expanded.CandidateGrid
import org.fcitx.fcitx5.android.input.candidates.expanded.GridCell

/**
 * Span lookup for lists the paging adapter does not own (strip mirror and nine-key local words).
 *
 * D: the span model is [CandidateGrid] — the same one the paged engine grid uses. The previous
 * implementation measured each word with [android.graphics.Paint] and stretched rows on its own,
 * which is why one grid could show rows of 2, 3, 4 and 6 cells at the same time. Now the cells are
 * built once (input order preserved) and the lookup only reports `cells[position].span`.
 */
class StripSpanLookup(
    private val texts: List<String>,
    private val columns: Int,
    private val spanForText: ((String) -> Int)? = null,
) : GridLayoutManager.SpanSizeLookup() {

    private val cells = if (spanForText == null) CandidateGrid.buildGrid(texts, columns)
        else texts.mapIndexed { index, word -> GridCell(word, index, 1) }

    override fun getSpanSize(position: Int): Int {
        val cell = cells.getOrNull(position) ?: return 1
        return spanForText?.invoke(cell.text) ?: cell.span
    }

    /**
     * First item at or after [position] that starts a new row.
     *
     * Scrolling to a mid-row item keeps the earlier items of that row on screen, which is why the
     * expanded window looked like a copy of the strip even with a non-zero offset.
     */
    fun rowStartAtOrAfter(position: Int): Int {
        if (cells.isEmpty()) return 0
        val index = position.coerceIn(0, cells.lastIndex)
        val rowStarts = CandidateGrid.rowStarts(cells.indices.map(::getSpanSize), columns)
        return rowStarts.firstOrNull { it >= index } ?: 0
    }
}
