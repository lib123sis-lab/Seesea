/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.expanded.window

import androidx.paging.LoadState
import androidx.recyclerview.widget.GridLayoutManager
import com.google.android.flexbox.FlexboxLayoutManager
import timber.log.Timber
import org.fcitx.fcitx5.android.input.candidates.expanded.CandidateGrid
import org.fcitx.fcitx5.android.input.candidates.expanded.ExpandedCandidateLayout
import org.fcitx.fcitx5.android.input.candidates.expanded.ExpandedPageState
import org.fcitx.fcitx5.android.input.candidates.expanded.PagingCandidateViewAdapter

/** One grid measurement model for the mirrored strip, paged engine and page shortcuts. */
internal class ExpandedGridPages(
    private val layoutProvider: () -> ExpandedCandidateLayout,
    private val adapterProvider: () -> PagingCandidateViewAdapter,
    private val attached: () -> Boolean,
    private val preferred: () -> Int,
    private val paged: () -> Int,
    private val updatePagedColumns: (Int) -> Unit,
    private val refreshStrip: () -> Unit,
) {
    private val candidateLayout get() = layoutProvider()
    private val adapter get() = adapterProvider()
    private val preferredColumns get() = preferred()
    private val pagedColumns get() = paged()

    /**
     * The grid's span lookup (SpanHelper) indexes the paging adapter's own item list. Once a mirror
     * adapter is installed that list is empty, so the lookup must fall back to one span per item.
     */
    private var pagedSpanLookup: GridLayoutManager.SpanSizeLookup? = null

    /**
     * Mirror adapter layout: install a [StripSpanLookup] built with the same [CandidateGrid] model
     * as the paged grid, and pin the manager to the same column count so both lists share the row
     * rhythm (the old lookup measured text on its own and disagreed with [SpanHelper]).
     *
     * @return the installed lookup so callers can map a local index to its row start.
     */
    fun installStripSpanLookup(
        texts: List<String>,
        columns: Int = preferredColumns,
        spanForText: ((String) -> Int)? = null,
    ): StripSpanLookup? =
        (candidateLayout.recyclerView.layoutManager as? GridLayoutManager)?.let { manager ->
            if (pagedSpanLookup == null) pagedSpanLookup = manager.spanSizeLookup
            if (manager.spanCount != columns) manager.spanCount = columns
            StripSpanLookup(texts, columns, spanForText).also { manager.spanSizeLookup = it }
        }

    /** Column count of the candidate list that is attached. */
    val gridColumns: Int
        get() = (candidateLayout.recyclerView.adapter as? StripCandidateListAdapter)?.columns
            ?: pagedColumns

    /**
     * Rows that fit on screen. Page math is derived from this instead of the engine's 48-item
     * paging window, so the strip label ("1/N") follows the grid the user sees.
     */
    fun rowsPerPage(): Int {
        val height = candidateLayout.recyclerView.height
        val rowHeight = candidateLayout.densityRowHeightPx
        if (height <= 0 || rowHeight <= 0) return DEFAULT_ROWS_PER_PAGE
        return (height / rowHeight).coerceAtLeast(1)
    }

    /** Cells shown per page: columns times visible rows. Published so the strip label agrees. */
    fun itemsPerPage(): Int =
        ((gridColumns / CandidateGrid.MIN_WORD_UNITS) * rowsPerPage()).coerceAtLeast(1).also {
            ExpandedPageState.publishItemsPerPage(it)
        }

    fun restorePagedSpanLookup() {
        updatePagedColumns(preferredColumns)
        (candidateLayout.recyclerView.layoutManager as? GridLayoutManager)?.apply {
            pagedSpanLookup?.let { spanSizeLookup = it }
            spanSizeLookup?.invalidateSpanIndexCache()
        }
    }

    private var pageIndicatorListenerInstalled = false
    private var pageIndicatorRefreshed = false

    /**
     * D4-C: publish the item count the grid will actually hold and refresh the strip label right
     * away. Without the refresh the bar keeps the denominator it read when the window attached,
     * which can still be the engine total (e.g. "1/90" for a grid of 7 cells).
     */
    fun publishGridTotal(totalItems: Int) {
        ExpandedPageState.publishTotalItems(totalItems.coerceAtLeast(0))
        updateMeasuredRows(totalItems)
        runCatching { refreshStrip() }
            .onFailure { Timber.w(it, "refresh candidate page indicator failed") }
    }

    var measuredRowStarts: List<Int> = emptyList()
        private set

    fun updateMeasuredRows(total: Int) {
        val grid = candidateLayout.recyclerView
        measuredRowStarts = emptyList()
        if (total <= 0 || grid.width <= 0 || grid.adapter?.itemCount != total) return
        val manager = grid.layoutManager ?: return
        val columns = gridColumns
        val spans = when (manager) {
            is GridLayoutManager -> List(total) { manager.spanSizeLookup.getSpanSize(it) }
            is FlexboxLayoutManager -> {
                val mirror = grid.adapter as? StripCandidateListAdapter
                List(total) { index ->
                    if (mirror != null) adapter.wordWidth?.span(mirror.cells[index].text, manager, columns) ?: 1
                    else adapter.spanAt(index, manager, columns)
                }
            }
            else -> return
        }
        measuredRowStarts = CandidateGrid.rowStarts(spans, columns)
        ExpandedPageState.publishRowCount(total, measuredRowStarts.size, rowsPerPage())
    }

    fun startPageObservation() {
        pageIndicatorRefreshed = false
        if (pageIndicatorListenerInstalled) return
        pageIndicatorListenerInstalled = true
        adapter.addLoadStateListener { states ->
            val grid = candidateLayout.recyclerView
            if (!attached() || grid.adapter !== adapter || pageIndicatorRefreshed ||
                states.refresh !is LoadState.NotLoading || !states.append.endOfPaginationReached
            ) return@addLoadStateListener
            pageIndicatorRefreshed = true
            val total = adapter.itemCount

            itemsPerPage()
            publishGridTotal(total)
        }
    }

    /**
     * Item 159/172: the strip page label is also a shortcut into the grid. A [GridLayoutManager]
     * offset is one-based per row, so the page is mapped to its first item instead of a pixel row.
     */
    fun scrollToPage(page: Int) {
        val recyclerView = candidateLayout.recyclerView
        val manager = recyclerView.layoutManager as? GridLayoutManager ?: return
        fun target(): Int {
            val count = recyclerView.adapter?.itemCount ?: 0
            if (count <= 0) return 0
            // D: a page is one screenful of cells, so the shortcut must jump by the same stride
            // the page indicator uses (the old fixed 48-item jump skipped whole screens).
            if (measuredRowStarts.isNotEmpty()) {
                val row = (page * rowsPerPage()).coerceIn(measuredRowStarts.indices)
                return measuredRowStarts[row].coerceIn(0, count - 1)
            }
            return (page * itemsPerPage()).coerceIn(0, count - 1)
        }
        if ((recyclerView.adapter?.itemCount ?: 0) <= 0) return
        manager.scrollToPositionWithOffset(target(), 0)
        recyclerView.post {
            if (attached() && (recyclerView.adapter?.itemCount ?: 0) > 0) {
                manager.scrollToPositionWithOffset(target(), 0)
            }
        }
    }

    private companion object {
        /** Fallback page height before the grid is measured (four rows at most). */
        const val DEFAULT_ROWS_PER_PAGE = 4
    }
}
