// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import android.content.Context
import android.content.SharedPreferences
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceProvider
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.theme.ThemeManager

/** Existing registered UI preferences only; runtime/internal, online consent and trust identity are excluded. */
object AndroidBackupPreferences {
    internal val extraKeys = AndroidBackupRestoreRules.extras.mapValues { it.value.keys }

    internal fun uiProviders(group: AndroidKeyboardSettingsRestore.Group): List<ManagedPreferenceProvider> {
        val prefs = AppPrefs.getInstance()
        return when (group) {
            AndroidKeyboardSettingsRestore.Group.INPUT ->
                listOf(prefs.keyboard, prefs.candidates, prefs.symbols, prefs.personal, prefs.advanced)
            AndroidKeyboardSettingsRestore.Group.APPEARANCE -> listOf(ThemeManager.prefs)
            AndroidKeyboardSettingsRestore.Group.CLIPBOARD -> listOf(prefs.clipboard)
        }
    }

    internal fun uiProviders() = AndroidKeyboardSettingsRestore.Group.entries.flatMap { uiProviders(it) }

    // The destination detects its own device workaround. A portable backup cannot override it.
    internal fun portablePreferences(providers: List<ManagedPreferenceProvider>) =
        providers.flatMap { it.managedPreferences.values }.filterNot { it.key == "vivo_keypress_workaround" }

    fun allowedKeys(): Map<String, Set<String>> = extraKeys +
        ("default" to portablePreferences(uiProviders()).map { it.key }.toSet())

    fun capture(context: Context): ByteArray {
        // Explicit providers: do not automatically migrate keys registered by a future credential provider.
        val registered = portablePreferences(uiProviders())
        return capture(registered, BackupTypingControls.capture(context)) {
            context.getSharedPreferences(it, Context.MODE_PRIVATE)
        }
    }

    internal fun capture(registered: List<ManagedPreference<*>>, controls: Map<String, Any> = emptyMap(),
                         preferences: (String) -> SharedPreferences): ByteArray {
        val allowed = extraKeys + ("default" to registered.map { it.key }.toSet())
        val defaultValues = registered.groupBy { it.sharedPreferences }.flatMap { (store, entries) ->
            val snapshot = store.all
            entries.map { it.key to snapshot[it.key] }
        }.toMap()
        val stores = (extraKeys.keys - BackupTypingControls.STORE).associateWith { preferences(it).all } +
            ("default" to defaultValues)
        return BackupPreferenceValues.encode(stores + (BackupTypingControls.STORE to controls), allowed)
    }
}
