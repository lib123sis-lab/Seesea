// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.prefs

import android.content.SharedPreferences

/** Apply only the explicitly requested upgrade defaults, once; later user edits survive. */
object V060RequestedDefaults {
    const val APPEARANCE_APPLIED = "v060_requested_appearance_applied"
    const val ENGLISH_APPLIED = "v060_requested_english_hint_applied"

    fun applyAppearance(preferences: SharedPreferences) {
        if (preferences.getBoolean(APPEARANCE_APPLIED, false)) return
        preferences.edit().putBoolean("glass_enabled", true).putBoolean("key_border", true)
            .putBoolean("key_ripple_effect", true).remove("character_interaction_hint")
            .putBoolean(APPEARANCE_APPLIED, true).apply()
    }

    fun applyEnglish(preferences: SharedPreferences, update: () -> Boolean) {
        if (preferences.getBoolean(ENGLISH_APPLIED, false)) return
        if (update()) preferences.edit().putBoolean(ENGLISH_APPLIED, true).apply()
    }
}
