/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import android.view.ViewGroup
import androidx.annotation.CallSuper
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.google.android.flexbox.FlexboxLayoutManager
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.candidates.CandidateItemUi
import org.fcitx.fcitx5.android.input.candidates.CandidateViewHolder
import org.fcitx.fcitx5.android.design.DesignTokens
import splitties.dimensions.dp
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.wrapContent

open class HorizontalCandidateViewAdapter(val theme: Theme) :
    RecyclerView.Adapter<CandidateViewHolder>() {

    init {
        setHasStableIds(true)
    }

    var candidates: Array<String> = arrayOf()
        private set

    /**
     * Engine index of every displayed candidate. Once a hidden word is skipped, display position
     * and engine index differ, and the whole commit path must keep using the engine index.
     */
    var nativeIndices: IntArray = IntArray(0)
        private set

    var total = -1
        private set

    /** U4: strip width in px, published by the RecyclerView's `onSizeChanged`. */
    var availableWidth: Int = 0

    /**
     * U4: only the auto-fill style allocates width by position; the other styles keep their own
     * equal/zero minimums. Set by the component before [updateCandidates].
     */
    var perPositionWidth: Boolean = false

    /**
     * Item 129: publish incrementally instead of rebuilding the strip. Stable ids are the engine
     * indices, so DiffUtil can keep the holders (and their click listeners) alive for candidates
     * that merely moved; only changed/inserted/removed chips are rebound.
     */
    fun updateCandidates(
        data: Array<String>,
        total: Int,
        indices: IntArray = IntArray(data.size) { it },
        rebindWidths: Boolean = false,
    ) {
        require(indices.size == data.size) { "candidate texts and engine indices must be aligned" }
        val oldCandidates = candidates
        val oldIndices = nativeIndices
        this.candidates = data
        this.nativeIndices = indices
        this.total = total
        if (oldCandidates.isEmpty() && data.isEmpty()) return
        if (oldIndices.contentEquals(indices)) {
            // Renew click tickets and widths without invalidating stable positions.
            if (rebindWidths) {
                notifyItemRangeChanged(0, data.size)
                return
            }
            if (oldCandidates.contentEquals(data)) return
        }
        DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize() = oldCandidates.size

            override fun getNewListSize() = data.size

            override fun areItemsTheSame(oldPosition: Int, newPosition: Int): Boolean =
                oldIndices.getOrElse(oldPosition) { oldPosition } ==
                        indices.getOrElse(newPosition) { newPosition }

            override fun areContentsTheSame(oldPosition: Int, newPosition: Int): Boolean =
                !rebindWidths && oldPosition == newPosition && oldCandidates.size == data.size &&
                    (!perPositionWidth || oldCandidates.firstOrNull() == data.firstOrNull()) &&
                    oldCandidates[oldPosition] == data[newPosition]
        }, true).dispatchUpdatesTo(this)
    }

    /** Remove one displayed candidate by engine index (used right after hiding that word). */
    fun removeNative(nativeIndex: Int) {
        val position = nativeIndices.indexOf(nativeIndex)
        if (position < 0) return
        candidates = candidates.filterIndexed { index, _ -> index != position }.toTypedArray()
        nativeIndices = nativeIndices.filterIndexed { index, _ -> index != position }.toIntArray()
        notifyItemRemoved(position)
    }

    override fun getItemCount() = candidates.size

    /**
     * Engine index is unique per displayed candidate (local ones get negative indices), so it is
     * stable across re-renders even when two candidates share the same text. Hash-based ids could
     * collide between duplicate or hidden-word-filtered chips.
     */
    override fun getItemId(position: Int) = nativeIndices.getOrElse(position) { position }.toLong()

    @CallSuper
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CandidateViewHolder {
        val ui = CandidateItemUi(parent.context, theme)
        ui.root.apply {
            val horizontal = dp(DesignTokens.Spacing.candidateChip)
            setPadding(horizontal, 0, horizontal, 0)
            minimumWidth = dp(DesignTokens.Size.candidateMinWidth)
            layoutParams = FlexboxLayoutManager.LayoutParams(wrapContent, matchParent)
        }
        return CandidateViewHolder(ui)
    }

    @CallSuper
    override fun onBindViewHolder(holder: CandidateViewHolder, position: Int) {
        val text = candidates[position]
        holder.ui.text.text = text
        holder.text = text
        holder.idx = nativeIndices.getOrElse(position) { position }
        // Item 136: TalkBack announces the position in the strip. The numeric suffix keeps this
        // readable without a new localized string resource.
        holder.itemView.contentDescription = "${holder.text} ${position + 1}/${itemCount}"
        // m02745: the strip cells draw text and separators only. Selection/highlight tinting by
        // index or source is intentionally gone; the bar must not look like a focused list.
        holder.ui.setLocalSource(false)
    }

    /**
     * U4: give the first chip at least its content width (capped to 60% of the strip) and split
     * what remains evenly between the other chips. Measure the decorated text with its padding.
     */
    private fun FlexboxLayoutManager.LayoutParams.reserveHead(holder: CandidateViewHolder, position: Int) {
        val head = candidates.firstOrNull() ?: return
        if (!perPositionWidth || head.codePointCount(0, head.length) <= 2) return
        val stripWidth = availableWidth.takeIf { it > 0 }
            ?: holder.itemView.resources.displayMetrics.widthPixels
        if (stripWidth <= 0) return
        // The remaining slots must all reserve the same head, not their own text.
        val first = firstWidth(holder.ui.contentWidthPx(head), stripWidth)
            .coerceAtLeast(holder.itemView.minimumWidth)
        val minWidth = if (position == 0) {
            first
        } else {
            restWidth(stripWidth, first, itemCount - 1)
        }
        this.minWidth = minWidth
        flexGrow = 1f
    }

    /** Limit overflow after reserving touch width for nearby candidates. */
    private fun FlexboxLayoutManager.LayoutParams.capWidth(holder: CandidateViewHolder) {
        val text = holder.ui.text
        val stripWidth = availableWidth.takeIf { it > 0 }
            ?: holder.itemView.resources.displayMetrics.widthPixels
        val neighbors = (CandidateChipBudget.minChipCountOf(holder.text) - 1)
            .coerceIn(0, (itemCount - 1).coerceAtLeast(0))
        val cap = (stripWidth - neighbors * holder.itemView.minimumWidth)
            .coerceAtLeast(CandidateChipBudget.maxChipWidth(stripWidth, neighbors + 1))
        val contentCap = cap - holder.itemView.paddingLeft - holder.itemView.paddingRight
        if (cap <= 0 || contentCap <= 0) {
            // Unmeasured strip or a chip narrower than its own padding: nothing better to do
            // than keep the natural width instead of squeezing the text to nothing.
            text.maxWidth = Int.MAX_VALUE
            return
        }
        text.maxWidth = contentCap
        if (minWidth > cap) minWidth = cap
    }

    /** Calculate all constraints locally and request at most one layout per bind. */
    internal fun bindWidth(holder: CandidateViewHolder, position: Int, base: Int, grow: Float, pending: Boolean) {
        val item = holder.itemView
        val params = item.layoutParams as FlexboxLayoutManager.LayoutParams
        val previousMin = params.minWidth
        val previousGrow = params.flexGrow
        with(params) {
            minWidth = base
            flexGrow = grow
            reserveHead(holder, position)
            val word = holder.text
            if (word.length in 1..2 && word.all { it in '㐀'..'鿿' }) {
                val label = holder.ui.text
                val natural = kotlin.math.ceil(label.paint.measureText(word) /
                    label.textScaleX.coerceAtLeast(.01f)).toInt() + 2
                minWidth = maxOf(minWidth, natural + item.paddingLeft + item.paddingRight)
            }
            capWidth(holder)
            if (pending) {
                flexGrow = 0f
                minWidth = item.minimumWidth
            }
            if (previousMin != minWidth || previousGrow != flexGrow) item.layoutParams = this
        }
    }
}
