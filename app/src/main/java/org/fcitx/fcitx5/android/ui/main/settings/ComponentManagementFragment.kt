// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import android.os.Bundle
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment
import org.fcitx.fcitx5.android.utils.addPreference
import org.fcitx.fcitx5.android.utils.navigateWithAnim

/**
 * Component management: one list of component pages.
 *
 * All entries are built with the same resource-based helper the settings sections use, so title,
 * summary, icon and row styling stay identical for every component, including multi-device.
 */
class ComponentManagementFragment : PaddingPreferenceFragment() {
    override val compactPreferenceRows = true

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext())
        preferenceScreen.addPreference(
            R.string.settings_data_clipboard,
            getString(R.string.settings_data_clipboard_summary, ClipboardManager.itemCount),
            R.drawable.ic_baseline_content_paste_24
        ) { navigateWithAnim(SettingsRoute.Clipboard) }
        preferenceScreen.addPreference(
            R.string.i18n_models_misc_component_handwriting,
            R.string.i18n_models_misc_component_handwriting_summary,
            R.drawable.ic_baseline_edit_24
        ) { navigateWithAnim(SettingsRoute.HandwritingModels) }
        preferenceScreen.addPreference(
            R.string.i18n_models_misc_component_voice,
            R.string.i18n_models_misc_component_voice_summary,
            R.drawable.ic_baseline_keyboard_voice_24
        ) { navigateWithAnim(SettingsRoute.VoiceModels) }
        // §05: one multi-device detail page for every entry. Component management used to open
        // the older ComponentLinkFragment, which duplicated the page reached from clipboard,
        // home card/ring and the keyboard toolbar.
        preferenceScreen.addPreference(
            R.string.i18n_m2_toolbar_link,
            R.string.i18n_m2_component_link_summary,
            R.drawable.ic_baseline_sync_24
        ) { navigateWithAnim(SettingsRoute.ClipboardSync) }
    }
}
