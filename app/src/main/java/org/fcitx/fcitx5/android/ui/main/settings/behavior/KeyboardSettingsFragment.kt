/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.os.Bundle
import androidx.preference.SwitchPreferenceCompat
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.utils.navigateWithAnim

/** The keyboard owns size and toolbar editing. Show only everyday key choices here. */
class KeyboardSettingsFragment : org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment() {
    override val compactPreferenceRows = true

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        val ctx = requireContext()
        val numberRow = AppPrefs.getInstance().keyboard.showNumberRow
        preferenceScreen = preferenceManager.createPreferenceScreen(ctx).apply {
            addPreference(SwitchPreferenceCompat(ctx).apply {
                key = numberRow.key
                isPersistent = false
                isIconSpaceReserved = false
                setTitle(R.string.v2_numbers)
                isChecked = numberRow.getValue()
                setOnPreferenceChangeListener { _, value ->
                    numberRow.setValue(value as Boolean)
                    true
                }
            })
            KeyCustomEditor(ctx, this).attach().setOnPreferenceClickListener {
                this@KeyboardSettingsFragment.navigateWithAnim(SettingsRoute.KeyCustomization)
                true
            }
            addPreference(KeyOptions.longPress(ctx))
            addPreference(KeyOptions.feedback(ctx, vibration = true))
            addPreference(KeyOptions.feedback(ctx, vibration = false))
        }
    }
}
