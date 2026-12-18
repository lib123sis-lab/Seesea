/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.expanded.window

import android.content.res.Configuration
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.candidates.CandidateViewHolder
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.data.prefs.NineKeyPrefs
import org.fcitx.fcitx5.android.input.candidates.expanded.CandidateGrid
import org.fcitx.fcitx5.android.input.candidates.expanded.ExpandedCandidateLayout
import org.fcitx.fcitx5.android.input.candidates.expanded.GridPagingCandidateViewAdapter
import org.fcitx.fcitx5.android.input.candidates.expanded.SpanHelper
import org.fcitx.fcitx5.android.input.candidates.expanded.decoration.GridDecoration

class GridExpandedCandidateWindow :
    BaseExpandedCandidateWindow<GridExpandedCandidateWindow>() {

    /**
     * D: one rendering model for every list. Portrait phones always lay the grid out in
     * an even number of span units, so the paged grid, the strip mirror and the
     * nine-key mirror cannot disagree; landscape keeps the user's grid preference.
     */
    private val gridSpanCount: Int
        get() = if (context.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT) {
            CandidateGrid.PORTRAIT_COLUMNS
        } else if (NineKeyLocalCandidates.preedit() != null ||
            NineKeyLocalCandidates.texts().isNotEmpty()
        ) {
            // S4-5: the nine-key expanded grid uses the density preset's column count.
            NineKeyPrefs.expandedDensity(context).columns
        } else {
            AppPrefs.getInstance().keyboard.expandedCandidateGridSpanCountLandscape.getValue()
                .coerceAtLeast(CandidateGrid.MIN_COLUMNS)
        }

    override val preferredColumns: Int
        get() = maxOf(CandidateGrid.WORD_UNITS, gridSpanCount * CandidateGrid.MIN_WORD_UNITS)

    /** Item 153: an orientation or grid-pref change must reach a window that is already built. */
    override fun onAttached() {
        super.onAttached()
        val target = preferredColumns
        if (layoutManager.spanCount != target) {
            layoutManager.spanCount = target
            layoutManager.spanSizeLookup?.invalidateSpanIndexCache()
        }
    }

    override val adapter by lazy {
        object : GridPagingCandidateViewAdapter(theme) {
            override fun onBindViewHolder(holder: CandidateViewHolder, position: Int) {
                super.onBindViewHolder(holder, position)
                bindCandidateUiViewHolder(holder)
            }
        }
    }

    override val layoutManager by lazy {
        GridLayoutManager(context, preferredColumns).apply {
            spanSizeLookup = SpanHelper(adapter, this)
        }
    }

    override fun onCreateCandidateLayout(): ExpandedCandidateLayout =
        ExpandedCandidateLayout(context, theme).apply {
            recyclerView.apply {
                adapter = this@GridExpandedCandidateWindow.adapter
                layoutManager = this@GridExpandedCandidateWindow.layoutManager
                addItemDecoration(GridDecoration(dividerDrawable))
                addOnScrollListener(object : RecyclerView.OnScrollListener() {
                    override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                        (recyclerView.layoutManager as GridLayoutManager).apply {
                            pageUpBtn?.isEnabled = findFirstCompletelyVisibleItemPosition() > 0
                            pageDnBtn?.isEnabled =
                                findLastCompletelyVisibleItemPosition() < itemCount - 1
                        }
                    }
                })
            }
        }

    override fun prevPage() = scrollPage(layoutManager.findFirstCompletelyVisibleItemPosition(), false)

    override fun nextPage() = scrollPage(layoutManager.findLastCompletelyVisibleItemPosition(), true)
}
