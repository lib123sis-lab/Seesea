/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.data.keycustom

import android.content.Context
import android.content.SharedPreferences

/** [KeyCustomSpec] 的持久化：一个独立 prefs，键盘每次创建时读取。 */
object KeyCustomStore {

    private const val PREFS = "key_customizations"
    internal const val ENTRIES = "entries"
    internal const val PROFILES = "profiles-v2"

    // Rebuild the touch targets as well as the visible key surfaces.
    internal fun requiresNewKeys(key: String?) =
        key == null || key == ENTRIES || key == KeyModes.PREF || key in HandleMode.keys

    internal fun preferences(context: Context): SharedPreferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context): List<KeyCustomSpec> =
        KeyCustomSpecs.splitLegacy(KeyCustomSpecs.parseTable(preferences(context).getString(ENTRIES, "").orEmpty()))

    fun save(context: Context, specs: List<KeyCustomSpec>) {
        val scoped = KeyCustomSpecs.splitLegacy(specs)
        require(scoped.size <= KeyCustomSpecs.MAX_ENTRIES)
        preferences(context).edit().putString(ENTRIES, KeyCustomSpecs.format(scoped)).apply()
    }
}
