// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.clipboard

/** Two independent columns. Account for the decoration between vertically adjacent cards. */
internal object ClipboardGrid {
    const val ROW_DP = 44
    const val INSET_DP = 4

    fun imageHeight(row: Int, gap: Int) = 2 * row + gap

    fun textHeight(content: Int, row: Int, gap: Int): Int {
        val rows = (content.coerceAtLeast(1) + gap - 1) / (row + gap) + 1
        return rows * (row + gap) - gap
    }
}
