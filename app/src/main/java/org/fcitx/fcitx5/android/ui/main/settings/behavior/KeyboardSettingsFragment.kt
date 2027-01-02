/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.os.Bundle
import androidx.annotation.StringRes
import androidx.preference.Preference
import org.fcitx.fcitx5.android.ui.main.settings.widgets.settingsSwitch
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.KeySounds
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.utils.navigateWithAnim

class KeyboardSettingsFragment : org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment() {
    override val compactPreferenceRows = true

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        val ctx = requireContext()
        val keyboard = AppPrefs.getInstance().keyboard
        fun toggle(pref: ManagedPreference.PBool, @StringRes label: Int) =
            ctx.settingsSwitch(pref.key, label, pref.getValue()) {
                pref.setValue(it)
                true
            }
        preferenceScreen = preferenceManager.createPreferenceScreen(ctx).apply {
            addPreference(toggle(keyboard.showNumberRow, R.string.v2_numbers))
            addPreference(toggle(keyboard.candidatePinyin, R.string.v2_candidate_pinyin))
            KeyCustomEditor(ctx, this).attach().setOnPreferenceClickListener {
                this@KeyboardSettingsFragment.navigateWithAnim(SettingsRoute.KeyCustomization)
                true
            }
            addPreference(Preference(ctx).apply {
                key = "key_sound_picker"
                isPersistent = false
                layoutResource = R.layout.preference_key_sound
                setTitle(R.string.key_sound_title)
                summaryProvider = Preference.SummaryProvider<Preference> {
                    KeySounds.current().displayName(ctx)
                }
                setOnPreferenceClickListener {
                    this@KeyboardSettingsFragment.navigateWithAnim(SettingsRoute.KeySoundPicker)
                    true
                }
            })
            addPreference(KeyOptions.feedback(ctx, vibration = true))
            addPreference(KeyOptions.feedback(ctx, vibration = false))
        }
    }
}
