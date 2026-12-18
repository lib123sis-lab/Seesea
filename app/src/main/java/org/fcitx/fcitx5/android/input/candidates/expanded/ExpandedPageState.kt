/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates.expanded

/**
 * Page size of the expanded grid, shared with the strip's page label.
 *
 * The label used to divide the engine's candidate total by a fixed 48-item page, which produced
 * "1/8" above a screen that visibly held 17 cells. The window publishes the size it really draws
 * (`columns × visible rows`) through [publishItemsPerPage]; the strip then asks [pageCount] for the
 * denominator, so the label and the grid agree. [FALLBACK_ITEMS_PER_PAGE] keeps the label sane
 * before the first measurement (portrait: three columns times four rows).
 */
internal object ExpandedPageState {

    const val FALLBACK_ITEMS_PER_PAGE = CandidateGrid.PORTRAIT_COLUMNS * 4

    @Volatile
    private var measuredItemsPerPage = 0

    @Volatile
    private var publishedTotalItems = 0

    @Volatile private var measuredPages: Pair<Int, Int>? = null

    fun publishRowCount(total: Int, rows: Int, perPage: Int) {
        measuredPages = if (total > 0 && rows > 0 && perPage > 0)
            total to (1 + (rows - 1) / perPage) else null
    }

    /** Called by the window whenever its grid size is known (attach / layout change). */
    fun publishItemsPerPage(itemsPerPage: Int) {
        if (itemsPerPage > 0) measuredItemsPerPage = itemsPerPage
    }

    /**
     * D4: number of items the window actually put into its grid.
     *
     * The engine keeps reporting whole-list totals (90, 42) even when the dropdown only renders a
     * handful of remaining-code candidates; dividing that total produced "1/90" above seven cells.
     * The window publishes the real grid size instead, and blank trailing pages disappear because
     * the denominator can no longer exceed what the grid holds.
     */
    fun publishTotalItems(total: Int) {
        measuredPages = null
        publishedTotalItems = total.coerceAtLeast(0)
    }

    fun totalItems(): Int = publishedTotalItems

    fun itemsPerPage(): Int =
        measuredItemsPerPage.takeIf { it > 0 } ?: FALLBACK_ITEMS_PER_PAGE

    /** Grid pages needed for the published item count — the denominator of the "1/N" label. */
    fun pageCount(): Int = pageCount(publishedTotalItems)

    /** Grid pages needed for [total] cells. */
    fun pageCount(total: Int): Int {
        if (total <= 0) return 1
        measuredPages?.let { if (it.first == total) return it.second }
        val perPage = itemsPerPage()
        return (total + perPage - 1) / perPage
    }

    /** Test seam: restore the fallback after a unit test published synthetic values. */
    fun resetForTests() {
        measuredPages = null
        measuredItemsPerPage = 0
        publishedTotalItems = 0
    }
}
