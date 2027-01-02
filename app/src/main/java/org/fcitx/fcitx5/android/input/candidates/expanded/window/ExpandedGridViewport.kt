/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.expanded.window

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.flexbox.FlexboxLayoutManager
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.bind
import org.fcitx.fcitx5.android.input.candidates.CandidatePageState
import org.fcitx.fcitx5.android.input.candidates.expanded.ExpandedCandidateLayout
import org.fcitx.fcitx5.android.input.candidates.expanded.ExpandedPageState

/** Owns the grid view's layout callbacks, empty label and scroll position across adapter swaps. */
internal class ExpandedGridViewport(
    private val candidateLayout: ExpandedCandidateLayout,
    private val pages: ExpandedGridPages,
    private val attached: () -> Boolean,
    private val updateEmptyState: () -> Unit,
) {
    private val grid get() = candidateLayout.recyclerView
    private val emptyView = TextView(candidateLayout.context)

    fun install(theme: Theme) {
        with(grid) {
            itemAnimator = null
            isFocusable = true
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
                if (r - l != oldR - oldL || b - t != oldB - oldT) post {
                    if (attached()) pages.updateMeasuredRows(ExpandedPageState.totalItems())
                }
            }
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    CandidatePageState.setPage(firstVisibleRow() / pages.rowsPerPage())
                }
            })
            addOnChildAttachStateChangeListener(object : RecyclerView.OnChildAttachStateChangeListener {
                override fun onChildViewAttachedToWindow(view: View) { grid.post { updateEmptyState() } }
                override fun onChildViewDetachedFromWindow(view: View) { grid.post { updateEmptyState() } }
            })
        }
        emptyView.apply {
            text = EMPTY_CANDIDATES
            textSize = 14f
            gravity = Gravity.CENTER
            visibility = View.GONE
            theme.bind(this) { view, palette -> view.setTextColor(palette.candidateTextColor) }
        }
        // Center the label over the grid column, not the whole layout: the embedded keyboard
        // strip occupies the trailing 15% and would push a parent-centered label off-center.
        if (grid.id == View.NO_ID) grid.id = View.generateViewId()
        candidateLayout.addView(
            emptyView,
            ConstraintLayout.LayoutParams(
                ConstraintLayout.LayoutParams.WRAP_CONTENT,
                ConstraintLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topToTop = ConstraintLayout.LayoutParams.PARENT_ID
                bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
                startToStart = grid.id
                endToEnd = grid.id
            }
        )
    }

    // A cell can occupy an entire row. Prefer the manager's span lookup, then measured row starts.
    private fun firstVisibleRow(): Int {
        val manager = grid.layoutManager
        val first = when (manager) {
            is LinearLayoutManager -> manager.findFirstVisibleItemPosition()
            is FlexboxLayoutManager -> manager.findFirstVisibleItemPosition()
            else -> 0
        }.coerceAtLeast(0)
        val columns = pages.gridColumns.coerceAtLeast(1)
        if (manager is GridLayoutManager) return manager.spanSizeLookup.getSpanGroupIndex(first, columns)
        val starts = pages.measuredRowStarts
        if (starts.isEmpty()) return first / columns
        val index = starts.binarySearch(first)
        return if (index >= 0) index else -index - 2
    }

    fun updateEmptyLabel(singleCharOnly: Boolean, canShow: Boolean) {
        val count = grid.adapter?.itemCount ?: 0
        emptyView.text = if (singleCharOnly) EMPTY_SINGLE_CHAR_CANDIDATES else EMPTY_CANDIDATES
        emptyView.visibility = if (canShow && count == 0) View.VISIBLE else View.GONE
    }

    class Anchor(val text: String, val top: Int)

    fun anchor(): Anchor? {
        val manager = grid.layoutManager as? GridLayoutManager ?: return null
        val first = manager.findFirstVisibleItemPosition()
        val text = (grid.adapter as? StripCandidateListAdapter)?.cells?.getOrNull(first)?.text ?: return null
        val top = manager.findViewByPosition(first)?.top ?: return null
        return Anchor(text, top - grid.paddingTop)
    }

    fun restorePosition(anchor: Anchor?) {
        // Scrolling an empty adapter leaves an invalid pending position for the next layout.
        val adapter = grid.adapter ?: return
        if (adapter.itemCount == 0) return
        val manager = grid.layoutManager
        if (anchor != null && manager is GridLayoutManager && adapter is StripCandidateListAdapter) {
            val index = adapter.cells.indexOfFirst { it.text == anchor.text }
            if (index >= 0) {
                manager.scrollToPositionWithOffset(index, anchor.top)
                return
            }
        }
        candidateLayout.resetPosition()
    }

    private companion object {
        /** Item 167: the repo already hardcodes the left column's 简拼/撤销 labels. */
        const val EMPTY_CANDIDATES = "没有更多候选"

        /** M-32：「单字」筛选后没有单字符候选时的空态。 */
        const val EMPTY_SINGLE_CHAR_CANDIDATES = "没有单字候选"
    }
}
