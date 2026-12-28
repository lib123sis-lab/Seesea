// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import android.content.Context
import android.content.SharedPreferences
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceProvider
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.keyboard.KeyboardModeStore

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
            AndroidKeyboardSettingsRestore.Group.APPLICATION -> emptyList()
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
        val packs = PortablePreferences.packs.values.map { pack ->
            val snapshot = pack.export(context)
            check(snapshot.all { (store, row) -> row.keys.all { it in pack.rules[store].orEmpty() } }) {
                "Unregistered portable preference"
            }
            snapshot
        }
        return capture(registered, BackupTypingControls.capture(context), PortablePreferences.merge(packs)) {
            context.getSharedPreferences(it, Context.MODE_PRIVATE)
        }
    }

    internal fun capture(registered: List<ManagedPreference<*>>, controls: Map<String, Any> = emptyMap(),
                         portable: Map<String, Map<String, Any>>? = null,
                         preferences: (String) -> SharedPreferences): ByteArray {
        val allowed = extraKeys + ("default" to registered.map { it.key }.toSet())
        val defaultValues = registered.groupBy { it.sharedPreferences }.flatMap { (store, entries) ->
            val snapshot = store.all
            entries.map { pref ->
                val value = snapshot[pref.key]
                // An empty tone means the theme chooses it, including the penguin theme.
                pref.key to value.takeUnless { pref.key == org.fcitx.fcitx5.android.data.KeySound.PREFERENCE && it == "" }
            }
        }.toMap()
        val stores = AndroidBackupRestoreRules.existing.filterKeys { it != BackupTypingControls.STORE }
            .mapValues { (name, rules) ->
                val fields = preferences(name).all.filterKeys { it in rules }
                if (portable != null && name == KeyboardModeStore.IME_PREFS)
                    fields + KeyboardPreferencePack.projection(portable) else fields
            } +
            ("default" to defaultValues) + (BackupTypingControls.STORE to controls)
        if (portable == null) return BackupPreferenceValues.encode(stores, allowed)
        val resets = PortablePreferences.resetMarkers(stores, allowed)
        return BackupPreferenceValues.encode(
            PortablePreferences.merge(listOf(stores, portable, mapOf(PortablePreferences.RESETS to resets))), allowed
        )
    }
}
