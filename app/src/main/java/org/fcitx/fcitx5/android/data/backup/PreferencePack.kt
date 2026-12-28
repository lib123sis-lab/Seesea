// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import android.content.Context
import android.content.SharedPreferences

/** Only registered portable keys cross the archive boundary. Stores may use a different on-disk representation. */
internal interface PreferencePack {
    val rules: Map<String, Map<String, BackupPreferenceRules.Rule>>
    fun export(context: Context): Map<String, Map<String, Any>>
    fun normalize(admitted: Map<String, Map<String, Any>>) = admitted
    fun writes(context: Context, values: Map<String, Map<String, Any>>): Map<String, Map<String, Any?>> = values
    fun store(context: Context, name: String): SharedPreferences =
        context.getSharedPreferences(name, Context.MODE_PRIVATE)
    fun applied(context: Context, values: Map<String, Map<String, Any>>) {}
}

internal object PortablePreferences {
    val packs = mapOf(
        AndroidKeyboardSettingsRestore.Group.INPUT to KeyboardPreferencePack,
        AndroidKeyboardSettingsRestore.Group.APPLICATION to AppPreferencePack,
    )

    // A missing key in an older or partial archive must never clear a newer setting.
    // A new archive records the exact set of keys that deliberately use their built-in default.
    const val RESETS = "portable-defaults"
    const val DEFAULT = "default"
    private val resetRule = BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING_SET, maxStringLength = 128)
    private val resetStores = AndroidToolbarSettingsRestore.storeRules.keys + DEFAULT

    fun rules(existing: Map<String, Map<String, BackupPreferenceRules.Rule>>) =
        merge(listOf(existing, mapOf(RESETS to resetStores.associateWith { resetRule })) + packs.values.map { it.rules })

    fun <V> merge(parts: List<Map<String, Map<String, V>>>): Map<String, Map<String, V>> {
        val output = linkedMapOf<String, MutableMap<String, V>>()
        for (part in parts) for ((store, fields) in part) {
            val row = output.getOrPut(store) { linkedMapOf() }
            check(row.keys.intersect(fields.keys).isEmpty()) { "Duplicate backup registration in $store" }
            row.putAll(fields)
        }
        return output
    }

    fun selected(pack: PreferencePack, source: Map<String, Map<String, Any>>): Map<String, Map<String, Any>> {
        val admitted = pack.rules.mapValues { (name, keys) ->
            source[name].orEmpty().filterKeys { it in keys }
        }.filterValues { it.isNotEmpty() }
        return if (admitted.isEmpty()) emptyMap() else pack.normalize(admitted).filterValues { it.isNotEmpty() }
    }

    fun resetMarkers(stores: Map<String, Map<String, *>>, allowed: Map<String, Set<String>>): Map<String, Set<String>> =
        resetStores.associateWith { store ->
            allowed[store].orEmpty().filterTo(linkedSetOf()) { key -> stores[store]?.get(key) == null }
        }.filterValues { it.isNotEmpty() }

    fun resets(decoded: Map<String, Map<String, Any>>, store: String, allowed: Set<String>): Set<String> =
        (decoded[RESETS]?.get(store) as? Set<*>).orEmpty().filterIsInstance<String>()
            .filterTo(linkedSetOf()) { it in allowed && it !in decoded[store].orEmpty() }
}
