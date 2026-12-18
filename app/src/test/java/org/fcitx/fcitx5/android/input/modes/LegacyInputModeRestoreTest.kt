// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.modes

import org.fcitx.fcitx5.android.data.prefs.LegacyInputModeRestore

import android.content.SharedPreferences
import org.fcitx.fcitx5.android.data.backup.AndroidBackupRestoreRules
import org.fcitx.fcitx5.android.data.backup.BackupPreferenceRules
import org.fcitx.fcitx5.android.data.backup.BackupPreferenceValues
import org.fcitx.fcitx5.android.data.backup.KeyboardSettingsRestore
import org.fcitx.fcitx5.android.data.keyboard.KeyboardModeStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class LegacyInputModeRestoreTest {

    @Test
    fun backupLegacyModeSelectsCanonicalModeAfterRestore() {
        val decoded = decodeBackup(mapOf("mode" to "HANDWRITING"))
        val plan = requireNotNull(LegacyInputModeRestore.plan(decoded))
        val modes = MemoryPreferences(
            "current" to "pinyin_26",
            "enabled" to "pinyin_26,pinyin_9",
            "order" to "pinyin_26,pinyin_9,handwriting,english",
            "legacy_mapped" to true,
        )
        val inputTools = MemoryPreferences("mode" to "PINYIN", "nine-key" to false)

        assertTrue(LegacyInputModeRestore.apply(modes.shared, inputTools.shared, plan))

        assertEquals("handwriting", modes.shared.getString("current", null))
        assertEquals("HANDWRITING", inputTools.shared.getString("mode", null))
        assertFalse(inputTools.shared.getBoolean("nine-key", true))
        // The settings page and the keyboard controller both read this same store.
        assertEquals("handwriting", KeyboardModeStore(modes.shared, { null }).snapshot().selectedId)
    }

    @Test
    fun legacyNineKeyProjectionChoosesNineKeyVariant() {
        assertEquals("pinyin_9", requireNotNull(
            LegacyInputModeRestore.plan(decodeBackup(mapOf("mode" to "PINYIN", "nine-key" to true)))).modeId)
        // Old archives did not carry `nine-key`; keep the documented 26-key fallback.
        assertEquals("pinyin_26", requireNotNull(
            LegacyInputModeRestore.plan(decodeBackup(mapOf("mode" to "PINYIN")))).modeId)
    }

    @Test
    fun backupDecodeCarriesLegacyModeIntoKeyboardRestorePlan() {
        val rules = AndroidBackupRestoreRules.rules(emptyList(), emptyList())
        val payload = BackupPreferenceValues.encode(
            mapOf("input-tools" to mapOf("mode" to "ENGLISH", "nine-key" to false)),
            mapOf("input-tools" to setOf("mode", "nine-key")),
        )
        val plan = KeyboardSettingsRestore.decode(payload, rules, emptySet())
        assertEquals("english", requireNotNull(plan.legacyMode).modeId)
    }

    private fun decodeBackup(inputTools: Map<String, Any>): Map<String, Any> {
        val rules = AndroidBackupRestoreRules.rules(emptyList(), emptyList())
        val payload = BackupPreferenceValues.encode(
            mapOf("input-tools" to inputTools),
            mapOf("input-tools" to setOf("mode", "nine-key")),
        )
        return BackupPreferenceRules.decode(payload, rules)["input-tools"].orEmpty()
    }

    /** Minimal in-memory SharedPreferences; only the calls used by KeyboardModeStore are proxied. */
    private class MemoryPreferences(vararg initial: Pair<String, Any>) {
        val values = linkedMapOf(*initial)
        val shared: SharedPreferences = Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java),
        ) { proxy, method, args ->
            when (method.name) {
                "getString" -> values[args!![0] as String] as? String ?: args[1]
                "getBoolean" -> values[args!![0] as String] as? Boolean ?: args[1]
                "getAll" -> LinkedHashMap(values)
                "contains" -> values.containsKey(args!![0] as String)
                "edit" -> editor()
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.get(0)
                "toString" -> "MemoryPreferences"
                else -> error("unexpected SharedPreferences.${method.name}")
            }
        } as SharedPreferences

        private fun editor(): SharedPreferences.Editor {
            val changes = LinkedHashMap<String, Any?>()
            return Proxy.newProxyInstance(
                SharedPreferences.Editor::class.java.classLoader,
                arrayOf(SharedPreferences.Editor::class.java),
            ) { proxy, method, args ->
                when (method.name) {
                    "putString", "putBoolean", "putInt", "putLong", "putFloat" -> {
                        changes[args!![0] as String] = args[1]
                        proxy
                    }
                    "remove" -> {
                        changes[args!![0] as String] = null
                        proxy
                    }
                    "clear" -> {
                        values.clear()
                        proxy
                    }
                    "commit", "apply" -> {
                        for ((key, value) in changes) if (value == null) values.remove(key) else values[key] = value
                        true
                    }
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> proxy === args?.get(0)
                    "toString" -> "MemoryPreferences.Editor"
                    else -> error("unexpected SharedPreferences.Editor.${method.name}")
                }
            } as SharedPreferences.Editor
        }
    }
}
