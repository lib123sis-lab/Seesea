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
import org.fcitx.fcitx5.android.input.candidates.expanded.CandidateGrid
import org.fcitx.fcitx5.android.input.candidates.expanded.ExpandedCandidateLayout
import org.fcitx.fcitx5.android.input.candidates.expanded.GridPagingCandidateViewAdapter
import org.fcitx.fcitx5.android.input.candidates.expanded.SpanHelper
import org.fcitx.fcitx5.android.input.candidates.expanded.decoration.GridDecoration

class GridExpandedCandidateWindow :
    BaseExpandedCandidateWindow<GridExpandedCandidateWindow>() {

    /** Portrait and nine-key use the same four-cell grid. Other landscape layouts can fit more. */
    override val preferredColumns: Int
        get() {
            if (context.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT ||
                NineKeyLocalCandidates.preedit() != null || NineKeyLocalCandidates.texts().isNotEmpty()
            ) return CandidateGrid.WORD_UNITS
            val columns = AppPrefs.getInstance().keyboard.expandedCandidateGridSpanCountLandscape.getValue()
            return maxOf(CandidateGrid.WORD_UNITS, columns * CandidateGrid.MIN_WORD_UNITS)
        }

    /** An existing window can reattach in a different orientation. */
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
