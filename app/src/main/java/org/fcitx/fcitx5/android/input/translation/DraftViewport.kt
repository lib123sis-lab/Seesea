// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

internal object DraftViewport {
    /** Budget the language controls and the transparent gap above the deck exactly once. */
    fun deckOffset(glass: Boolean, panelHeight: Int?, languageHeight: Int, gap: Int): Int =
        if (glass && panelHeight != null) maxOf(panelHeight, languageHeight) + gap else 0

    /** Caller supplies actual wrapped line count and pixel metrics from the active text view. */
    fun height(lines: Int, expanded: Boolean, lineHeight: Int, minimum: Int, spacing: Int): Int {
        val visible = lines.coerceIn(1, if (expanded) 4 else 2)
        return maxOf(minimum + spacing * (visible - 1), visible * lineHeight + spacing / 2)
    }
}
