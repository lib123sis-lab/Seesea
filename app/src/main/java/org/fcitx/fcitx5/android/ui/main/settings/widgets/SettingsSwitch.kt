// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.widgets

import android.content.Context
import androidx.annotation.StringRes
import androidx.preference.SwitchPreferenceCompat

/** For rows whose owner writes the setting. Permission requests may reject a change. */
internal fun Context.settingsSwitch(
    id: String, @StringRes label: Int, checked: Boolean, change: (Boolean) -> Boolean
) = SwitchPreferenceCompat(this).apply {
    key = id
    isPersistent = false
    isIconSpaceReserved = false
    isSingleLineTitle = false
    setTitle(label)
    isChecked = checked
    setOnPreferenceChangeListener { _, value -> value is Boolean && change(value) }
}
