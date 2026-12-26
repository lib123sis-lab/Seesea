// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.backup

import android.content.SharedPreferences
import org.fcitx.fcitx5.android.data.backup.AndroidBackupPreferences
import org.fcitx.fcitx5.android.data.backup.BackupPreferenceValues
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy

class AndroidBackupPreferencesTest {
    @Test fun actualAdapterReadsOnlyRegisteredAndExplicitExtraKeysWithoutWriting() {
        var defaultReads = 0
        fun store(values: Map<String, Any>, onRead: () -> Unit = {}): SharedPreferences = Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences::class.java)) { proxy, method, args ->
            when (method.name) {
                "getAll" -> { onRead(); HashMap(values) }
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.get(0)
                else -> error("unexpected preference call: ${method.name}")
            }
        } as SharedPreferences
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
