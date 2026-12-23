// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import android.graphics.Rect
import android.view.View
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.R

/** Recompute on every resize or preference insertion. All rows are present at once. */
internal class AboutLayout : RecyclerView.LayoutManager() {
    override fun generateDefaultLayoutParams() = RecyclerView.LayoutParams(-1, -2)

    override fun onLayoutChildren(recycler: RecyclerView.Recycler, state: RecyclerView.State) {
        if (state.isPreLayout) return
        detachAndScrapAttachedViews(recycler)
        val room = height - paddingTop - paddingBottom
        val span = width - paddingStart - paddingEnd
        if (state.itemCount == 0 || room <= 0 || span <= 0) return
        val column = List(state.itemCount) { recycler.getViewForPosition(it).also { v -> addView(v) } }
        val density = column.first().resources.displayMetrics.density
        val x = paddingLeft
        val bounds = column.map { row ->
            val lp = row.layoutParams as RecyclerView.LayoutParams
            Rect().also {
                calculateItemDecorationsForChild(row, it)
                it.left += lp.leftMargin
                it.right += lp.rightMargin
                it.top += lp.topMargin
                it.bottom += lp.bottomMargin
            }
        }
        val free = (room - bounds.sumOf { it.top + it.bottom }).coerceAtLeast(column.size)
        val rowDp = free / density / column.size
        val compact = rowDp < 55
        val narrow = span / density < 330 || rowDp < 41
        // Only the default portrait layout owns these sizes. Keep larger user fonts untouched.
        val titleSp = 16f
        val detailSp = 14f
        fun TextView.aboutSize(sp: Float) {
            setTag(R.id.about_managed_size, true)
            textSize = sp
        }
        val textHeights = IntArray(column.size)
        val desired = column.mapIndexed { i, row ->
            val title = row.findViewById<TextView>(android.R.id.title)
            val detail = row.findViewById<TextView>(android.R.id.summary)
            val icon = row.findViewById<View>(R.id.about_app_icon)
            row.minimumHeight = 0
            if (icon != null) {
                val size = (density * (if (narrow) 34 else if (compact) 42 else 50)).toInt()
                icon.layoutParams.apply { width = size; height = size }
                val gap = (density * (if (compact) 1 else 6)).toInt()
                row.setPaddingRelative(row.paddingStart, gap, row.paddingEnd, gap)
                row.findViewById<TextView>(R.id.about_app_name).apply {
                    includeFontPadding = false
                    isVerticalScrollBarEnabled = false
                }
                row.findViewById<TextView>(R.id.about_app_version).apply {
                    includeFontPadding = false
                    isVerticalScrollBarEnabled = false
                    (layoutParams as android.view.ViewGroup.MarginLayoutParams).topMargin = gap
                }
            }
            if (row is TextView) {
                row.setPaddingRelative(row.paddingStart, 0, row.paddingEnd, 0)
                row.aboutSize(detailSp)
                row.gravity = android.view.Gravity.CENTER_VERTICAL
                row.isVerticalScrollBarEnabled = false
                row.includeFontPadding = false
            } else if (title != null) {
                val block = title.parent as? android.widget.RelativeLayout
                block?.apply {
                    minimumHeight = 0
                    setPaddingRelative(paddingStart, 0, paddingEnd, 0)
                }
                title.aboutSize(titleSp)
                detail?.aboutSize(detailSp)
                title.isVerticalScrollBarEnabled = false
                title.includeFontPadding = false
                detail?.apply {
                    isVerticalScrollBarEnabled = false
                    includeFontPadding = false
                    if (text.startsWith("https://")) maxLines = 2
                }
            }
            val inset = bounds[i]
            val w = (span - inset.left - inset.right).coerceAtLeast(1)
            val naturalHeight = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            row.measure(exact(w), naturalHeight)
            // A wrapped URL needs both lines even when most other rows fit on one.
            textHeights[i] = when {
                icon != null -> row.measuredHeight
                row is TextView -> row.measuredHeight
                title != null -> title.measuredHeight +
                    (detail?.takeIf { it.visibility == View.VISIBLE }?.measuredHeight ?: 0) +
                    (if (detail?.visibility == View.VISIBLE) 5 * density else 4 * density).toInt()
                else -> 0
            }
            val min = if (icon != null) 52 else if (row is TextView) 22 else if (detail?.visibility == View.VISIBLE) 48 else 42
            maxOf(row.measuredHeight, (min * density).toInt())
        }
        val reserved = textHeights.sum()
        val keepText = reserved <= free
        val extra = free - reserved
        val flexible = desired.indices.sumOf { (desired[it] - textHeights[it]).coerceAtLeast(0) }
        var weight = desired.sum()
        var remaining = free
        var y = paddingTop
        column.forEachIndexed { i, row ->
            val inset = bounds[i]
            val h = if (weight <= remaining) desired[i] + (remaining - weight) / (column.size - i)
                else if (i == column.lastIndex) remaining
                else if (keepText && flexible > 0) textHeights[i] +
                    (extra.toLong() * (desired[i] - textHeights[i]).coerceAtLeast(0) / flexible).toInt()
                else (remaining.toLong() * desired[i] / weight).toInt()
            remaining -= h
            weight -= desired[i]
            val bottom = y + h + inset.top + inset.bottom
            row.measure(exact(span - inset.left - inset.right), exact(h))
            layoutDecoratedWithMargins(row, x, y, x + span, bottom)
            y = bottom
        }
    }

    private fun exact(size: Int) = View.MeasureSpec.makeMeasureSpec(size.coerceAtLeast(0), View.MeasureSpec.EXACTLY)
}
