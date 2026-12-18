/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.common

import android.graphics.Path
import android.graphics.RectF
import androidx.preference.Preference
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceGroupAdapter
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.design.DesignTokens

/** Joins adjacent settings in the same section. Shared by the card surface and its blur mask. */
internal class SettingsPreferenceCorners(density: Float) {
    private val outer = DesignTokens.Radius.settingsCard * density
    private val inner = 0f
    private val radii = Array(4) { edges ->
        val top = if (edges and TOP_JOINED != 0) inner else outer
        val bottom = if (edges and BOTTOM_JOINED != 0) inner else outer
        floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom)
    }

    fun joinedEdges(adapter: PreferenceGroupAdapter?, position: Int): Int {
        val current = adapter?.getItem(position) ?: return 0
        if (current is PreferenceGroup || current.isStandaloneCard()) return 0
        // Only adjacent ordinary preferences in the same group share a card.
        val section = current.parent as? PreferenceGroup ?: return 0
        val previous = adapter.getItem(position - 1)
        val next = adapter.getItem(position + 1)
        val top = if (previous.joins(section)) TOP_JOINED else 0
        val bottom = if (next.joins(section)) BOTTOM_JOINED else 0
        return top or bottom
    }

    private fun Preference?.joins(section: PreferenceGroup): Boolean =
        this != null && this !is PreferenceGroup && parent === section && !isStandaloneCard()

    private fun Preference.isStandaloneCard(): Boolean =
            layoutResource == R.layout.settings_about_header || layoutResource == R.layout.v2_preview

    fun addTo(path: Path, bounds: RectF, edges: Int) {
        path.addRoundRect(bounds, radii[edges], Path.Direction.CW)
    }

    companion object {
        const val TOP_JOINED = 1
        const val BOTTOM_JOINED = 2
    }
}
