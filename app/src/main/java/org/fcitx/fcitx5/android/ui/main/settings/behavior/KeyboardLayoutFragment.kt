// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.content.Context
import android.os.Bundle
import android.widget.TextView
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment

/** Preserve restored navigation to the old layout route as a read-only comparison. */
class KeyboardLayoutFragment : PaddingPreferenceFragment() {

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext())
        preferenceScreen.addPreference(PreviewPreference(requireContext()))
        preferenceScreen.addPreference(SegmentPreference(requireContext()))
        preferenceScreen.addPreference(Preference(requireContext()).apply {
            key = "layout_page_note"
            isPersistent = false
            isSelectable = false
            summary = getString(R.string.settings_keyboard_layout_note)
        })
    }

    /** 左右两张缩略图：左 QWERTY、右 QWERTZ，用来直观对比。 */
    private class PreviewPreference(context: Context) : Preference(context) {
        init {
            key = "layout_page_preview"
            isPersistent = false
            isSelectable = false
            layoutResource = R.layout.preference_seesea_layout_preview
        }

        override fun onBindViewHolder(holder: PreferenceViewHolder) {
            super.onBindViewHolder(holder)
            holder.findViewById(R.id.layout_preview_light)?.let {
                (it as KeyboardLayoutPreviewView).layout = KeyboardLayoutPreviewView.Layout.Qwerty
            }
            holder.findViewById(R.id.layout_preview_dark)?.let {
                (it as KeyboardLayoutPreviewView).layout = KeyboardLayoutPreviewView.Layout.Qwertz
            }
        }
    }

    private class SegmentPreference(context: Context) : Preference(context) {
        init {
            key = "layout_page_segment"
            isPersistent = false
            isSelectable = false
            layoutResource = R.layout.preference_widget_seesea_segments_qwertz
        }

        override fun onBindViewHolder(holder: PreferenceViewHolder) {
            super.onBindViewHolder(holder)
            val qwerty = holder.findViewById(R.id.segment_qwerty) as? TextView ?: return
            val qwertz = holder.findViewById(R.id.segment_qwertz) as? TextView ?: return
            qwerty.background = null
            qwertz.background = null
        }
    }
}
