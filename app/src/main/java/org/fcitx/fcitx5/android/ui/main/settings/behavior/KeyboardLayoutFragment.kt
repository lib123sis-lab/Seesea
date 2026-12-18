// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.content.Context
import android.os.Bundle
import android.widget.TextView
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment

/**
 * 「键盘布局」二级页：两张键盘缩略图 + QWERTY / QWERTZ 分段。
 *
 * QWERTZ 需要单独的键位表（fcitx 侧目前只有 qwerty 一种字母排布），所以这里先只做
 * 视觉切分并把 QWERTZ 标成「暂未支持」，避免给出选了却不生效的假开关。
 */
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

    /** QWERTY / QWERTZ 分段；QWERTZ 目前只影响预览，不改键位表。 */
    private class SegmentPreference(context: Context) : Preference(context) {
        init {
            key = "layout_page_segment"
            isPersistent = false
            layoutResource = R.layout.preference_widget_seesea_segments_qwertz
        }

        override fun onBindViewHolder(holder: PreferenceViewHolder) {
            super.onBindViewHolder(holder)
            val qwerty = holder.findViewById(R.id.segment_qwerty) as? TextView ?: return
            val qwertz = holder.findViewById(R.id.segment_qwertz) as? TextView ?: return
            qwerty.isSelected = true
            qwertz.isSelected = false
            qwertz.alpha = 0.45f
            qwertz.setOnClickListener(null)
        }
    }
}
