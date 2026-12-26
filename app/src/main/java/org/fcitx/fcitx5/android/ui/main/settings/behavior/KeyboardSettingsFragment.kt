/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.app.Dialog
import android.os.Bundle
import androidx.preference.Preference
import org.fcitx.fcitx5.android.input.toolbar.ToolbarPreferences
import androidx.preference.SwitchPreferenceCompat
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.utils.navigateWithAnim

class KeyboardSettingsFragment : org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment() {
    private var toolbarDialog: Dialog? = null

    override fun onDestroyView() {
        toolbarDialog?.dismiss()
        toolbarDialog = null
        super.onDestroyView()
    }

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
            addPreference(Preference(ctx).apply {
                isIconSpaceReserved = false
                isPersistent = false
                setTitle(R.string.i18n_m2_toolbar_manager)
                setOnPreferenceClickListener {
                    if (toolbarDialog?.isShowing != true) {
                        ToolbarPreferences.showDialog(ctx) { dialog ->
                            toolbarDialog = dialog
                            dialog.setOnDismissListener { toolbarDialog = null }
                            dialog.show()
                        }
                    }
                    true
                }
            })
            addPreference(KeyOptions.longPress(ctx))
            addPreference(KeyOptions.feedback(ctx, vibration = true))
            addPreference(KeyOptions.feedback(ctx, vibration = false))
        }
    }
}
