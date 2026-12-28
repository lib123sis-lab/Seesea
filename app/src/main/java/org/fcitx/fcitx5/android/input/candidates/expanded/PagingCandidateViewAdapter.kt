/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.expanded

import android.view.ViewGroup
import androidx.paging.PagingDataAdapter
import androidx.recyclerview.widget.DiffUtil
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.candidates.CandidateItemUi
import org.fcitx.fcitx5.android.input.candidates.CandidateViewHolder

open class PagingCandidateViewAdapter(val theme: Theme) :
    PagingDataAdapter<CandidateEntry, CandidateViewHolder>(diffCallback) {

    companion object {
        private val diffCallback = object : DiffUtil.ItemCallback<CandidateEntry>() {
            override fun areItemsTheSame(oldItem: CandidateEntry, newItem: CandidateEntry): Boolean {
                return oldItem.index == newItem.index
            }

            override fun areContentsTheSame(oldItem: CandidateEntry, newItem: CandidateEntry): Boolean {
                return oldItem == newItem
            }
        }
    }

    internal var wordWidth: ExpandedWordWidth? = null
    internal var candidateText: (Int, String) -> String = { _, raw -> raw }

    internal fun spanAt(position: Int, manager: androidx.recyclerview.widget.RecyclerView.LayoutManager,
                        columns: Int, extra: Int = 0): Int {
        if (position !in 0 until itemCount) return CandidateGrid.MIN_WORD_UNITS
        val entry = peek(position) ?: return CandidateGrid.MIN_WORD_UNITS
        val text = candidateText(entry.index, entry.text)
        return wordWidth?.span(text, manager, columns, extra) ?: CandidateGrid.MIN_WORD_UNITS
    }


    var offset = 0
        private set

    fun refreshWithOffset(offset: Int) {
        this.offset = offset
        refresh()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CandidateViewHolder {
        return CandidateViewHolder(CandidateItemUi(parent.context, theme, expanded = true).apply {
            enableWordScrolling()
        })
    }

    override fun onBindViewHolder(holder: CandidateViewHolder, position: Int) {
        val entry = getItem(position) ?: return
        holder.ui.resetWordScroll()
        holder.ui.text.text = candidateText(entry.index, entry.text)
        holder.text = entry.text
        holder.idx = entry.index
        // D: every cell shares one row height. The old length-class top gap made rows of the same
        // page sit at different offsets, which is what broke the column widths and the dividers.
        val params = holder.itemView.layoutParams as? ViewGroup.MarginLayoutParams
        if (params != null && params.topMargin != 0) {
            params.topMargin = 0
            holder.itemView.layoutParams = params
        }
    }
}
