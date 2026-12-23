/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.content.Context
import android.util.Log
import android.view.ViewGroup
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import splitties.dimensions.dp

/**
 * Keep the phone grid at three columns. Wider windows add columns for thumbnails only.
 * The tile height comes from [ThemeListAdapter.themeTileHeight] so the name label grows with the
 * system font scale instead of being clipped.
 */
class ResponsiveThemeListView(context: Context) : RecyclerView(context) {

    companion object {
        /** Phone default and fallback before first measure. */
        const val COLUMNS = 3

        /** Column gutter between tiles (R02b: 12dp columns / 16dp rows). */
        const val COLUMN_GAP_DP = 12

        /** Vertical gutter between rows. */
        const val ROW_GAP_DP = 8

        private const val TAG = "ThemeGrid"
    }

    private val columnGap = dp(COLUMN_GAP_DP)
    private val rowGap = dp(ROW_GAP_DP)

    var itemWidth = 0
        private set

    var itemHeight = dp(150)
        private set

    private var itemWidthFor = -1

    private var loggedFirstTile = false

    init {
        // Half a gutter on each outer edge; ThemeListItemDecoration adds the other half to every
        // tile. This keeps the three columns exactly equal instead of making the middle tile half
        // a gutter wider than the edge tiles.
        val halfColumn = columnGap / 2
        setPadding(halfColumn, 0, halfColumn, 0)
    }

    /**
     * Layout params of one single-span tile. Every theme card (preset, colour, scenery, gradient and
     * character alike) uses exactly this size, so a section with only one or two items still lays
     * its cards out at the same width/height as a full three-item row instead of stretching.
     */
    fun tileLayoutParams(): RecyclerView.LayoutParams =
        if (this::grid.isInitialized) grid.generateDefaultLayoutParams()
        else RecyclerView.LayoutParams(itemWidth, itemHeight)

    private lateinit var grid: GridLayoutManager

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0) return
        // Span width inside the horizontal padding, minus the decoration's half gutter on both
        // sides. Using the full view width here ignored the outer padding and let the middle tile
        // measure ~1.19:1 instead of the required 1.25:1.
        val columns = ThemeGridSize.columns((w / resources.displayMetrics.density).toInt())
        val spanWidth = (w - paddingLeft - paddingRight) / columns
        val width = spanWidth - 2 * (columnGap / 2)
        val height = ThemeListAdapter.themeTileHeight(context, width)
        if (!this::grid.isInitialized) {
            itemWidth = width
            itemWidthFor = w
            itemHeight = height
            grid = object : GridLayoutManager(context, columns) {
                init {
                    spanSizeLookup = object : SpanSizeLookup() {
                        override fun getSpanSize(position: Int): Int {
                            val adapter = this@ResponsiveThemeListView.adapter ?: return 1
                            val type = adapter.getItemViewType(position)
                            return if (ThemeListAdapter.isFullSpan(type)) grid.spanCount else 1
                        }
                    }
                }

                override fun generateDefaultLayoutParams() =
                    LayoutParams(itemWidth, itemHeight)
            }
            layoutManager = grid
            addItemDecoration(ThemeListItemDecoration(columnGap, rowGap))
            Log.d(TAG, "grid init: w=$w itemWidth=$itemWidth itemHeight=$itemHeight")
            applyTileSizeToChildren()
        } else if (itemWidthFor != w) {
            itemWidth = width
            itemWidthFor = w
            itemHeight = height
            grid.spanCount = columns
            recycledViewPool.clear()
            invalidateItemDecorations()
            Log.d(TAG, "grid resize: w=$w itemWidth=$itemWidth itemHeight=$itemHeight")
            applyTileSizeToChildren()
            requestLayout()
        }
    }

    /**
     * Self check: every laid-out single-span tile must measure exactly itemWidth x itemHeight.
     * A short section (1-2 cards) therefore cannot stretch its cards; the build log proves it and
     * logs a warning with the offending adapter position if a tile ever deviates.
     */
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (!this::grid.isInitialized) return
        var checked = 0
        var mismatch: String? = null
        for (i in 0 until childCount) {
            val child = getChildAt(i) ?: continue
            val lp = child.layoutParams as? GridLayoutManager.LayoutParams ?: continue
            if (lp.spanSize > 1) continue
            // Character cards define their own compact 1.25× height; the keyboard tile check only
            // applies to the standard gallery tiles.
            val position = getChildAdapterPosition(child)
            if (position == NO_POSITION) continue
            val type = adapter?.getItemViewType(position) ?: -1
            if (ThemeListAdapter.hasCustomHeight(type)) continue
            checked++
            if (child.width != itemWidth || child.height != itemHeight) {
                mismatch = mismatch
                    ?: "pos=${getChildAdapterPosition(child)} ${child.width}x${child.height}"
            }
        }
        if (checked == 0) return
        if (mismatch != null) {
            Log.w(TAG, "tile size mismatch $mismatch expected=${itemWidth}x${itemHeight}")
        } else if (!loggedFirstTile) {
            loggedFirstTile = true
            Log.d(TAG, "tile check: $checked laid-out tiles are ${itemWidth}x${itemHeight}")
        }
    }

    /**
     * Re-applies the tile size to children that are already bound. A child created before a width
     * change keeps the old params; forcing every single-span tile to the current size keeps short
     * sections (1-2 cards) identical to full rows after rotation or a window resize.
     */
    private fun applyTileSizeToChildren() {
        if (!this::grid.isInitialized) return
        for (i in 0 until childCount) {
            val child = getChildAt(i) ?: continue
            val lp = child.layoutParams as? GridLayoutManager.LayoutParams ?: continue
            if (lp.spanSize > 1) continue
            val position = getChildAdapterPosition(child)
            if (position == NO_POSITION) continue
            val type = adapter?.getItemViewType(position) ?: -1
            if (ThemeListAdapter.hasCustomHeight(type)) {
                val height = ThemeListAdapter.featureCardHeight(itemWidth)
                if (lp.width != ViewGroup.LayoutParams.MATCH_PARENT || lp.height != height) {
                    lp.width = ViewGroup.LayoutParams.MATCH_PARENT
                    lp.height = height
                    child.layoutParams = lp
                    requestLayout()
                }
                continue
            }
            if (lp.width == itemWidth && lp.height == itemHeight) continue
            // RecyclerView stores its ViewHolder in these attached layout params.
            // Replacing them during a resize loses that link on the next layout.
            lp.width = itemWidth
            lp.height = itemHeight
            child.layoutParams = lp
        }
    }
}
