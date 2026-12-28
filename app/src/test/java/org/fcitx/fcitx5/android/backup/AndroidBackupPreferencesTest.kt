// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.backup

import android.content.SharedPreferences
import org.fcitx.fcitx5.android.data.backup.AndroidBackupPreferences
import org.fcitx.fcitx5.android.data.backup.AndroidBackupRestoreRules
import org.fcitx.fcitx5.android.data.backup.BackupPreferenceRules
import org.fcitx.fcitx5.android.data.backup.BackupPreferenceValues
import org.fcitx.fcitx5.android.data.backup.KeyboardSettingsRestore
import org.fcitx.fcitx5.android.data.backup.PortablePreferences
import org.fcitx.fcitx5.android.data.backup.AndroidToolbarSettingsRestore
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy

class AndroidBackupPreferencesTest {
    @Test fun implicitThemeToneResetsExplicitSelectionOnlyInNewArchives() {
        val raw = mutableMapOf<String, Any>("vivo_keypress_workaround" to false, "keyboard_number_row" to true)
        val keyboard = AppPrefs(store(raw)).keyboard
        val registered = AndroidBackupPreferences.portablePreferences(listOf(keyboard))
        val rules = AndroidBackupRestoreRules.rules(registered, keyboard.managedPreferencesUi)
        fun plan(modern: Boolean) = KeyboardSettingsRestore.decode(
            AndroidBackupPreferences.capture(registered, portable = if (modern) emptyMap() else null) {
                store(emptyMap())
            }, rules, registered.map { it.key }.toSet())
        assertFalse("key_sound" in plan(false).reset)
        assertTrue("key_sound" in plan(true).reset)
        raw["key_sound"] = ""
        assertTrue("key_sound" in plan(true).reset)
        raw["key_sound"] = "adelie"
        val explicit = plan(true)
        assertFalse("key_sound" in explicit.reset)
        assertEquals("adelie", explicit.values["key_sound"])
        assertFalse("vivo_keypress_workaround" in explicit.reset)
    }

    @Test fun defaultMarkersAreScopedAndNeverClearAnExplicitValueOrUnknownKey() {
        val data = mapOf(
            "default" to mapOf("key_sound" to "system"),
            "input-toolbar" to mapOf("order" to "[]"),
            PortablePreferences.RESETS to mapOf(
                "default" to setOf("key_sound", "keyboard_number_row", "foreign"),
                "input-toolbar" to setOf("order", "grid-order", "invalid"),
                "key_customizations" to setOf("layout_pair")
            )
        )
        val plan = KeyboardSettingsRestore.plan(data, setOf("key_sound", "keyboard_number_row"))
        assertEquals(setOf("keyboard_number_row"), plan.reset)
        val toolbar = AndroidToolbarSettingsRestore.plan(data)
        assertEquals(mapOf("order" to "[]", "grid-order" to null), toolbar.values.getValue("input-toolbar"))
        assertEquals(mapOf("layout_pair" to null),
            AndroidToolbarSettingsRestore.plan(data, true).values.getValue("key_customizations"))
    }

    @Test fun duplicatePortabilityRulesAreRejected() {
        val a = mapOf("input-tools" to mapOf("enabled" to true))
        assertThrows(IllegalStateException::class.java) { PortablePreferences.merge(listOf(a, a)) }
    }

    private fun store(values: Map<String, Any>, onRead: () -> Unit = {}): SharedPreferences =
        Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences::class.java)) { proxy, method, args ->
            when (method.name) {
                "contains" -> values.containsKey(args!![0] as String)
                "getBoolean" -> values[args!![0] as String] as Boolean? ?: args[1]
                "getAll" -> { onRead(); HashMap(values) }
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.get(0)
                else -> error("unexpected preference call: ${method.name}")
            }
        } as SharedPreferences

    @Test fun candidatePinyinDefaultsOffAndOnlyBooleanValuesTravelWithKeyboardSettings() {
        val values = mutableMapOf<String, Any>("vivo_keypress_workaround" to false, "keyboard_number_row" to true)
        val keyboard = AppPrefs(store(values)).keyboard
        val pinyin = keyboard.candidatePinyin
        assertEquals("keyboard_candidate_pinyin", pinyin.key)
        assertFalse(pinyin.getValue())
        val registered = AndroidBackupPreferences.portablePreferences(listOf(keyboard))
        val rules = AndroidBackupRestoreRules.rules(registered, keyboard.managedPreferencesUi)
        fun roundTrip(): Map<String, Any> {
            val bytes = AndroidBackupPreferences.capture(registered) { store(emptyMap()) }
            return BackupPreferenceRules.decode(bytes, rules, skipUnknown = true).getValue("default")
        }
        val numberOnly = mapOf(keyboard.showNumberRow.key to true)
        assertEquals(numberOnly, roundTrip())
        for (enabled in listOf(true, false)) {
            values[pinyin.key] = enabled
            assertEquals(numberOnly + (pinyin.key to enabled), roundTrip())
        }
        values[pinyin.key] = "true"
        assertEquals(numberOnly, roundTrip())
    }

    @Test fun actualAdapterReadsOnlyRegisteredAndExplicitExtraKeysWithoutWriting() {
        var defaultReads = 0
        val defaults = store(mapOf("layout" to "qwerty", "haptics" to true, "pid" to 123,
            "api-token" to "SYNTHETIC_PRIVATE_TOKEN")) { defaultReads++ }
        val requested = mutableListOf<String>()
        val bytes = AndroidBackupPreferences.capture(listOf(ManagedPreference.PString(defaults, "layout", "qwerty"),
            ManagedPreference.PBool(defaults, "haptics", false))) { name ->
            requested.add(name)
            store(when (name) {
                "input-toolbar" -> mapOf("order" to "[]", "autoAfterCommit" to true, "secret" to "SYNTHETIC_TOOL_SECRET")
                "input-tools" -> mapOf("mode" to "PINYIN", "handwriting-pause-ms" to 1100L, "handwriting-local-capture" to true)
                "toolbar-visibility-v1" -> mapOf("Penguin" to false, "Voice" to true, "unrelated" to "SYNTHETIC_TOOL_SECRET")
                else -> emptyMap()
            })
        }
        val text = bytes.toString(Charsets.UTF_8)
        val decoded = BackupPreferenceValues.decode(bytes, mapOf(
            "default" to setOf("layout", "haptics"),
            "input-toolbar" to setOf("order", "autoAfterCommit"),
            "input-tools" to setOf("mode"),
            "nine-key-segmentation" to setOf("locks"),
            "toolbar-visibility-v1" to setOf("Penguin", "Clipboard", "Calculator", "Voice"),
            "handwriting-menu" to setOf("order", "hidden")
        ))
        assertNull(decoded["toolbar-visibility-v1"])
        assertFalse(text.contains("handwriting-pause-ms"))
        assertEquals(1, defaultReads)
        assertEquals(setOf("input-tools", "nine-key-segmentation", "input-toolbar", "key_customizations"), requested.toSet())
        assertTrue(text.contains("layout")); assertTrue(text.contains("autoAfterCommit")); assertTrue(text.contains("\"mode\""))
        assertFalse(text.contains("SYNTHETIC_")); assertFalse(text.contains("online-consent"))
        assertFalse(text.contains("handwriting-local-capture")); assertFalse(text.contains("\"pid\""))
    }
}
