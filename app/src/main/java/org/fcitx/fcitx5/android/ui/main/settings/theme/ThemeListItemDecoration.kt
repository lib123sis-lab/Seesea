/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.graphics.Rect
import android.view.View
import androidx.recyclerview.widget.RecyclerView

/**
 * Symmetric gutters for the three-column theme grid.
 *
 * Every item gets half a column gutter on each side; [ResponsiveThemeListView] adds the same half
 * gutter as horizontal padding, so the two outer margins equal the inner gutters and all three
 * columns are exactly the same width. Column and row spacing are separate (R02b: 12dp columns,
 * 16dp rows).
 *
 * Full-span rows (section headers, notes) use the same half gutter, which lines their text up with
 * the left edge of the cards instead of drifting right by half a gutter.
 */
class ThemeListItemDecoration(
    private val columnGap: Int,
    private val rowGap: Int = columnGap
) : RecyclerView.ItemDecoration() {

    override fun getItemOffsets(
        outRect: Rect,
        view: View,
        parent: RecyclerView,
        state: RecyclerView.State
    ) {
        val halfColumn = columnGap / 2
        val halfRow = rowGap / 2
        // Symmetric half gutters for every span. The RecyclerView itself supplies the other half
        // of the two outer gutters as horizontal padding. Giving edge columns a *full* gutter here
        // instead made the first/last tile ~half a gutter narrower than the middle tile, so the
        // compact character card in the middle measured 1.19:1 instead of the required 1.25:1.
        outRect.set(halfColumn, halfRow, halfColumn, halfRow)
    }
}
