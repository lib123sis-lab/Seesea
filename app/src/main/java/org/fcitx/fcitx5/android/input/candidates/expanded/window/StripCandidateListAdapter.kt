/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.candidates.expanded.window

import android.view.ViewGroup
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.flexbox.FlexboxLayoutManager
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.candidates.CandidateItemUi
import org.fcitx.fcitx5.android.input.candidates.CandidateViewHolder
import org.fcitx.fcitx5.android.input.candidates.expanded.enableWordScrolling
import org.fcitx.fcitx5.android.input.candidates.expanded.resetWordScroll
import org.fcitx.fcitx5.android.input.candidates.expanded.CandidateGrid
import org.fcitx.fcitx5.android.input.candidates.expanded.GridCell

/**
 * Mirrors the candidate strip: the expanded window shows exactly the chips the user can see.
 *
 * Nine-key local candidates never reach the engine, so paging the engine produced an empty window
 * for digit-only compositions. Rendering the strip snapshot keeps the window non-empty, and the
 * negative indices route taps back to the keyboard through the same selection path.
 *
 * D: the list is laid out with the shared [CandidateGrid] model. [cells] is the single source of
 * truth for row rhythm; [StripSpanLookup] reports the same spans to the [GridLayoutManager].
 */
class StripCandidateListAdapter(
    private val theme: Theme,
    private val texts: List<String>,
    private val indices: List<Int>,
    private val onClick: (index: Int, text: String) -> Unit,
    private val onLongClick: (index: Int, text: String, ui: CandidateItemUi) -> Unit = { _, _, _ -> },
    val columns: Int,
    private val rowHeightPx: Int,
    private val spanForText: ((String) -> Int)? = null,
    private val candidateText: (Int, String) -> String = { _, raw -> raw },
) : RecyclerView.Adapter<CandidateViewHolder>() {

    /** Cells of this list, in strip order. */
    val cells: List<GridCell> = if (spanForText == null) CandidateGrid.buildGrid(texts, columns)
        else texts.mapIndexed { index, text -> GridCell(text, index, 1) }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CandidateViewHolder =
        CandidateViewHolder(CandidateItemUi(parent.context, theme, expanded = true)).apply {
            if (spanForText != null) ui.enableWordScrolling()
            itemView.layoutParams = if ((parent as RecyclerView).layoutManager is FlexboxLayoutManager) {
                FlexboxLayoutManager.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, rowHeightPx).apply {
                    flexBasisPercent = CandidateGrid.flexCellFraction(columns)
                    flexGrow = 1f
                }
            } else {
                GridLayoutManager.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowHeightPx)
            }
        }

    override fun getItemCount(): Int = cells.size

    override fun onBindViewHolder(holder: CandidateViewHolder, position: Int) {
        val cell = cells[position]
        val text = cell.text
        val index = indices.getOrElse(cell.index) { -1 - cell.index }
        holder.ui.resetWordScroll()
        val flex = holder.itemView.layoutParams as? FlexboxLayoutManager.LayoutParams
        if (flex != null && spanForText != null) flex.flexBasisPercent = spanForText.invoke(text).toFloat() / columns
        val displayed = candidateText(index, text)
        holder.ui.text.text = displayed
        holder.text = text
        holder.idx = index
        // Item 161: TalkBack announces the position and the total item count.
        holder.itemView.contentDescription = "$displayed ${position + 1}/${cells.size}"
        holder.itemView.setOnClickListener { onClick(index, text) }
        holder.itemView.setOnLongClickListener {
            onLongClick(index, text, holder.ui)
            true
        }
    }
}
