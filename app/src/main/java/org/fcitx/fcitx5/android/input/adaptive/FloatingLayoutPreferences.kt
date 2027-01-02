// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.adaptive

import org.fcitx.fcitx5.android.data.keyboard.FloatingLayoutProfiles
import android.content.SharedPreferences

/** Keeps a complete profile in one edit; reading old keys never removes or rewrites them. */
internal class FloatingLayoutPreferences(private val preferences: SharedPreferences) {
    fun load(scope: FloatingLayoutProfiles.Scope): FloatingLayoutProfiles.Snapshot =
        FloatingLayoutProfiles.load(preferences.all, scope)

    fun save(scope: FloatingLayoutProfiles.Scope, snapshot: FloatingLayoutProfiles.Snapshot) {
        val editor = preferences.edit()
        FloatingLayoutProfiles.updates(scope, snapshot).forEach { (key, value) ->
            when (value) {
                is Boolean -> editor.putBoolean(key, value)
                is Float -> editor.putFloat(key, value)
                is Int -> editor.putInt(key, value)
                else -> error("Unsupported floating layout preference type")
            }
        }
        editor.apply()
    }
}
