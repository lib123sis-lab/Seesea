/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.expanded.window

import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.google.android.flexbox.AlignItems
import com.google.android.flexbox.FlexboxLayoutManager
import com.google.android.flexbox.JustifyContent
import org.fcitx.fcitx5.android.input.candidates.CandidateViewHolder
import org.fcitx.fcitx5.android.input.candidates.expanded.CandidateGrid
import org.fcitx.fcitx5.android.input.candidates.expanded.ExpandedCandidateLayout
import org.fcitx.fcitx5.android.input.candidates.expanded.PagingCandidateViewAdapter
import org.fcitx.fcitx5.android.input.candidates.expanded.decoration.FlexboxHorizontalDecoration
import org.fcitx.fcitx5.android.design.DesignTokens
import splitties.dimensions.dp
import splitties.views.dsl.core.wrapContent

class FlexboxExpandedCandidateWindow :
    BaseExpandedCandidateWindow<FlexboxExpandedCandidateWindow>() {

    override var pagedColumns = preferredColumns
        protected set

    override fun updatePagedColumns(columns: Int) {
        if (pagedColumns == columns) return
        pagedColumns = columns
        if (adapter.itemCount > 0) adapter.notifyItemRangeChanged(0, adapter.itemCount)
    }

    override val adapter by lazy {
        object : PagingCandidateViewAdapter(theme) {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CandidateViewHolder {
                return super.onCreateViewHolder(parent, viewType).apply {
                    itemView.apply {
                        minimumWidth = dp(DesignTokens.Size.candidateMinWidth)
                        layoutParams = FlexboxLayoutManager.LayoutParams(
                            wrapContent,
                            candidateRowHeightPx
                        ).apply {
                            flexBasisPercent = CandidateGrid.flexCellFraction(pagedColumns)
                            flexGrow = 1f
                        }
                    }
                }
            }

            override fun onBindViewHolder(holder: CandidateViewHolder, position: Int) {
                super.onBindViewHolder(holder, position)
                val params = holder.itemView.layoutParams as FlexboxLayoutManager.LayoutParams
                val extra = holder.itemView.paddingLeft + holder.itemView.paddingRight
                val span = spanAt(position, this@FlexboxExpandedCandidateWindow.layoutManager, pagedColumns, extra)
                params.flexBasisPercent = span.toFloat() / pagedColumns
                params.height = candidateRowHeightPx
                bindCandidateUiViewHolder(holder)
            }
        }
    }

    override val layoutManager by lazy {
        FlexboxLayoutManager(context).apply {
            justifyContent = JustifyContent.SPACE_AROUND
            alignItems = AlignItems.FLEX_START
        }
    }

    override fun onCreateCandidateLayout(): ExpandedCandidateLayout =
        ExpandedCandidateLayout(context, theme).apply {
            recyclerView.apply {
                adapter = this@FlexboxExpandedCandidateWindow.adapter
                layoutManager = this@FlexboxExpandedCandidateWindow.layoutManager
                addItemDecoration(FlexboxHorizontalDecoration(dividerDrawable))
                addOnScrollListener(object : RecyclerView.OnScrollListener() {
                    override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                        this@FlexboxExpandedCandidateWindow.layoutManager.apply {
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
