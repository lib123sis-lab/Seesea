// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.keycustom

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
