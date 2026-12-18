/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.data.macro

import android.content.Context
import android.content.SharedPreferences
import org.fcitx.fcitx5.android.utils.appContext
import timber.log.Timber

/**
 * Persistence for the G69 key-macro table.
 *
 * Follows the plain `SharedPreferences` store style already used by
 * `CandidateBarBackgroundStore` / `ToolbarPreferenceStore` (a dedicated prefs file, a `Context`
 * taken from [appContext]) rather than `AppPrefs`, whose `ManagedPreference` tree is a settings
 * screen and backup concern that the macro table is not part of yet.
 *
 * The table itself is stored as the text produced by [KeyMacros.format]. `KeyMacro.enabled` has no
 * text syntax, so the triggers of disabled entries are kept in a second key; [load] parses the
 * text and re-applies them, which makes `save`/`load` round-trip the toggle state.
 *
 * Every operation is wrapped in [runCatching]: a missing, locked (direct boot) or corrupted prefs
 * file yields an empty table / default state instead of crashing the keyboard process.
 */
object KeyMacroStore {
    const val PREFERENCES_NAME = "key_macros"

    private const val KEY_MACROS = "macros"
    private const val KEY_DISABLED_TRIGGERS = "disabled_triggers"
    private const val KEY_ENABLED = "enabled"

    private fun preferences(): SharedPreferences? = runCatching {
        appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    }.getOrNull()

    /** The stored table, or an empty list when storage cannot be read or holds no parseable line. */
    fun load(): List<KeyMacro> = runCatching {
        val prefs = preferences() ?: return@runCatching emptyList()
        val raw = prefs.getString(KEY_MACROS, "") ?: ""
        if (raw.isEmpty()) return@runCatching emptyList()
        val disabled = runCatching { prefs.getStringSet(KEY_DISABLED_TRIGGERS, emptySet()) }
            .getOrNull() ?: emptySet()
        KeyMacros.parse(raw).map { it.copy(enabled = it.trigger !in disabled) }
    }.getOrElse {
        Timber.w(it, "KeyMacroStore.load failed")
        emptyList()
    }

    /** Replaces the stored table; failures are logged and leave the previous value untouched. */
    fun save(macros: List<KeyMacro>) {
        runCatching {
            val prefs = preferences() ?: return@runCatching
            val disabled = macros.filterNot { it.enabled }.mapTo(HashSet()) { it.trigger }
            prefs.edit()
                .putString(KEY_MACROS, KeyMacros.format(macros))
                .putStringSet(KEY_DISABLED_TRIGGERS, disabled)
                .apply()
        }.onFailure {
            Timber.w(it, "KeyMacroStore.save failed")
        }
    }

    /** Master switch for the whole feature; off by default. */
    var enabled: Boolean
        get() = runCatching { preferences()?.getBoolean(KEY_ENABLED, false) ?: false }
            .getOrDefault(false)
        set(value) {
            runCatching { preferences()?.edit()?.putBoolean(KEY_ENABLED, value)?.apply() }
                .onFailure { Timber.w(it, "KeyMacroStore.enabled failed") }
        }
}
