// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.utils

/**
 * Central switchboard for behaviour changes that must be reversible per installation.
 * The registry itself is storage-agnostic; [FeatureFlags] binds it to SharedPreferences.
 */
class FeatureFlagRegistry(private val store: MutableMap<String, Boolean> = mutableMapOf()) {

    enum class Flag(val key: String, val default: Boolean) {
        VOICE_WAVEFORM("voice.waveform", true),
        VOICE_MULTILINGUAL("voice.multilingual", true),
        SECURE_PAIRING_WINDOWS("clipboard.secure_windows", false),
        CLIPBOARD_PAUSE_SCREEN_OFF("clipboard.pause_screen_off", false),
        QUICK_SETTINGS_TILES("qs.tiles", true)
    }

    fun isEnabled(flag: Flag): Boolean = store[flag.key] ?: flag.default

    fun set(flag: Flag, enabled: Boolean) {
        store[flag.key] = enabled
    }

    fun snapshot(): Map<String, Boolean> = Flag.entries.associate { it.key to isEnabled(it) }
}