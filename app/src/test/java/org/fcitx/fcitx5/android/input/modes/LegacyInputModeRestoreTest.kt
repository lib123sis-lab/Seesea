// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.modes

import org.fcitx.fcitx5.android.data.prefs.LegacyInputModeRestore

import org.fcitx.fcitx5.android.MemoryPreferences
import org.fcitx.fcitx5.android.data.backup.AndroidBackupRestoreRules
import org.fcitx.fcitx5.android.data.backup.BackupPreferenceRules
import org.fcitx.fcitx5.android.data.backup.BackupPreferenceValues
import org.fcitx.fcitx5.android.data.backup.KeyboardSettingsRestore
import org.fcitx.fcitx5.android.data.keyboard.KeyboardModeStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
