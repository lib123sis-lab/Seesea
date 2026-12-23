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
    internal val extraKeys = mapOf(
        BackupTypingControls.STORE to BackupTypingControls.rules.keys,
        "input-tools" to setOf("mode", "nine-key", "handwriting-pause-ms", "nine_key_pinned_candidates"),
        "nine-key-segmentation" to setOf("locks"),
        "input-toolbar" to (ToolbarSettingsRestore.liftRules.keys + setOf("hidden", "order", "grid-hidden", "grid-order", "autoAfterCommit")),
        LegacyToolbarVisibilitySchema.STORE to LegacyToolbarVisibilitySchema.KEYS,
        "key_customizations" to (setOf("entries") + org.fcitx.fcitx5.android.data.keycustom.BarBindings.keys),
        "handwriting-menu" to setOf("order", "hidden")
    )

    internal fun uiProviders(): List<ManagedPreferenceProvider> {
        val prefs = AppPrefs.getInstance()
        return listOf(prefs.keyboard, prefs.candidates, prefs.clipboard, prefs.symbols, prefs.advanced, prefs.personal, ThemeManager.prefs)
    }

    fun allowedKeys(): Map<String, Set<String>> = extraKeys +
        ("default" to uiProviders().flatMap { it.managedPreferences.values }.map { it.key }.toSet())

    fun capture(context: Context): ByteArray {
        // Explicit providers: do not automatically migrate keys registered by a future credential provider.
        val registered = uiProviders().flatMap { it.managedPreferences.values }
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
