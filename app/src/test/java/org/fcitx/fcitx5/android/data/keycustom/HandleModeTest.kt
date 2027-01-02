// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.keycustom

import org.fcitx.fcitx5.android.input.keycustom.KeyBindings
import org.fcitx.fcitx5.android.input.keycustom.KeyCatalog
import org.fcitx.fcitx5.android.data.backup.AndroidBackupPreferences
import org.fcitx.fcitx5.android.data.backup.AndroidToolbarSettingsRestore
import org.fcitx.fcitx5.android.data.backup.BackupPreferenceRules
import org.fcitx.fcitx5.android.data.backup.BackupPreferenceValues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HandleModeTest {
    private val store = "key_customizations"
    private val rules = mapOf(store to AndroidToolbarSettingsRestore.customRules)

    @Test fun onlyTheTwoBarHandlesAreRecognizedAndTriggerKeyboardRefresh() {
        assertEquals(setOf("heightHandle", "liftHandle"), HandleMode.keys)
        for (id in HandleMode.keys) {
            assertTrue(HandleMode.isHandle(KeyRef("bar", id)))
            assertFalse(HandleMode.isHandle(KeyRef("pinyin_26", id)))
            assertTrue(KeyCustomStore.requiresNewKeys(id))
        }
        assertFalse(HandleMode.isHandle(KeyRef("bar", "entries")))
        assertFalse(HandleMode.isHandle(KeyRef("bar", "liftL")))
        assertFalse(KeyCustomStore.requiresNewKeys("profiles-v2"))
        assertEquals(HandleMode.ENABLED, HandleMode.read(null))
        assertEquals(HandleMode.ENABLED, HandleMode.read("unknown"))
    }

    @Test fun backupAndRestoreKeepAllNineCombinationsDistinct() {
        assertEquals(setOf("ENABLED", "HIDDEN", "OFF"), HandleMode.entries.map { it.name }.toSet())
        for (upper in HandleMode.entries) for (lower in HandleMode.entries) {
            val values = mapOf(store to mapOf("heightHandle" to upper.name, "liftHandle" to lower.name))
            val bytes = BackupPreferenceValues.encode(values, AndroidBackupPreferences.extraKeys)
            assertEquals(values, BackupPreferenceRules.decode(bytes, rules))
        }
    }

    @Test fun keyModesCoverAllLayoutsAndRetainDistinctSlotsAcrossBackup() {
        assertTrue(KeyCustomStore.requiresNewKeys(KeyModes.PREF))
        assertEquals(KeyCatalog.modeKeys, BindableKeys.all)
        assertTrue(KeyCatalog.modeKeys.none { HandleMode.isHandle(it) })
        for (layout in org.fcitx.fcitx5.android.data.keyboard.KeyboardMode.compatible) {
            assertTrue(layout.id, KeyCatalog.modeKeys.any { it.layout == layout.id })
        }
        for (key in listOf(
            KeyRef("bar", "words"), KeyRef("bar", "liftL"), KeyRef("bar", "liftR"),
            KeyRef("bar", "t-more"), KeyRef("bar", "t-night"), KeyRef("pinyin_26", "num1"),
            KeyRef("pinyin_9", "side"), KeyRef("pinyin_9", "n1"), KeyRef("english", "a"),
            KeyRef("symbols", "\\"), KeyRef("symbols", "，"), KeyRef("symbols", "space"),
            KeyRef("numbers", "1"), KeyRef("handwriting", "center"), KeyRef("de", "ü"),
            KeyRef("stroke", "丨"), KeyRef("ko", "ㅂ"), KeyRef("ru", "й")
        )) assertTrue(key.toString(), key in KeyCatalog.modeKeys)
        val all = KeyCatalog.modeKeys.associateWith { HandleMode.HIDDEN }
        val raw = KeyModes.encode(all)
        assertEquals(all, KeyModes.decode(raw))
        val key = KeyRef("pinyin_26", "a")
        val modes = mapOf(key to HandleMode.OFF, KeyRef("english", "a") to HandleMode.HIDDEN)
        val bindings = mapOf(KeySlot(key, KeyGesture.UP) to KeyBinding.Text("甲"))
        val source = mapOf(store to mapOf(KeyModes.PREF to KeyModes.encode(modes),
            KeyBindings.ENTRIES to BindingCodec.encode(bindings), "heightHandle" to "OFF"))
        val bytes = BackupPreferenceValues.encode(source, AndroidBackupPreferences.extraKeys)
        val restored = AndroidToolbarSettingsRestore.plan(bytes, customOnly = true).values.getValue(store)
        assertEquals("OFF", restored["heightHandle"])
        assertEquals(modes, KeyModes.decode(restored.getValue(KeyModes.PREF) as String))
        assertEquals(bindings, BindingCodec.decode(restored.getValue(KeyBindings.ENTRIES) as String))
    }

    @Test fun importKeepsOnlyUniqueCurrentKeysAndDoesNotResetModesOnRejectedData() {
        fun restore(raw: String): String? {
            val bytes = BackupPreferenceValues.encode(
                mapOf(store to mapOf(KeyModes.PREF to raw)), AndroidBackupPreferences.extraKeys)
            return BackupPreferenceRules.decode(bytes, rules, skipUnknown = true)[store]?.get(KeyModes.PREF) as? String
        }
        val mixed = """[["pinyin_26","a","OFF"],["bar","t-more","HIDDEN"],["bar","t-more","OFF"],
            ["bar","liftHandle","OFF"],["retired","a","OFF"],["english","unknown","HIDDEN"],
            ["handwriting","center","invalid"],["pinyin_9","side","HIDDEN"],[1],null,{}]"""
        assertFalse(AndroidToolbarSettingsRestore.customRules.getValue(KeyModes.PREF).accepts(mixed))
        assertEquals(mapOf(KeyRef("pinyin_26", "a") to HandleMode.OFF, KeyRef("pinyin_9", "side") to HandleMode.HIDDEN),
            KeyModes.decode(requireNotNull(restore(mixed))))
        assertEquals("[]", restore("[]"))
        assertEquals(null, restore("""[["obsolete","word","OFF"]]"""))
        assertEquals(null, restore("invalid"))
    }

    @Test fun rejectMalformedModesEvenThoughMissingLocalValuesUseTheDefault() {
        for (id in HandleMode.keys) {
            for (invalid in listOf("", "hidden", "OFF ", " ENAblED", "DISABLED", "false", false, 2)) {
                val bytes = BackupPreferenceValues.encode(
                    mapOf(store to mapOf(id to invalid)), AndroidBackupPreferences.extraKeys)
                val result = runCatching { BackupPreferenceRules.decode(bytes, rules) }
                assertTrue("$id = $invalid", result.exceptionOrNull() is IllegalArgumentException)
            }
        }
    }
}
