// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import android.content.Context
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceViewHolder
import androidx.preference.SwitchPreferenceCompat
import com.google.android.material.color.MaterialColors
import org.fcitx.fcitx5.android.R

/** Common, non-persistent presentation for the existing resource managers. */
internal object ResourceModelPreferences {
    fun overview(context: Context, title: String, description: String) = Preference(context).apply {
        this.title = title; summary = description; isSelectable = false; isIconSpaceReserved = false
    }
    fun category(context: Context, label: String) = PreferenceCategory(context).apply { title = label }
    fun empty(context: Context, label: String) = Preference(context).apply {
        title = label; isSelectable = false; isIconSpaceReserved = false
    }
    fun toggle(context: Context, label: String) = SwitchPreferenceCompat(context).apply {
        title = label; isPersistent = false; isIconSpaceReserved = false
    }
    fun status(context: Context, label: String) = StatusPreference(context).apply {
        title = label; summary = context.getString(R.string.i18n_models_checking); isSelectable = false; isIconSpaceReserved = false
    }
    fun action(context: Context, label: String, description: String) = Preference(context).apply {
        title = label; summary = description; isIconSpaceReserved = false
    }

    /**
     * Status rows pair a short title with one explanatory line. The stock preference theme may
     * paint both with translucent theme colors, which reads washed out on the glass cards; pin
     * them to the opaque on-surface palette and keep the note at least 0.85x the title size.
     */
    internal class StatusPreference(context: Context) : Preference(context) {
        override fun onBindViewHolder(holder: PreferenceViewHolder) {
            super.onBindViewHolder(holder)
            val titleView = holder.findViewById(android.R.id.title) as? TextView ?: return
            val summaryView = holder.findViewById(android.R.id.summary) as? TextView ?: return
            titleView.setTextColor(
                MaterialColors.getColor(
                    context,
                    com.google.android.material.R.attr.colorOnSurface,
                    ContextCompat.getColor(context, R.color.settings_text)
                )
            )
            summaryView.setTextColor(
                MaterialColors.getColor(
                    context,
                    com.google.android.material.R.attr.colorOnSurfaceVariant,
                    ContextCompat.getColor(context, R.color.settings_secondary)
                )
            )
            val minimumSummaryPx = titleView.textSize * 0.85f
            if (summaryView.textSize < minimumSummaryPx) {
                summaryView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, minimumSummaryPx)
            }
        }
    }
}
