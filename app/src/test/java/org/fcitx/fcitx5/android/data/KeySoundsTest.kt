// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data

import org.fcitx.fcitx5.android.MemoryPreferences
import org.fcitx.fcitx5.android.data.backup.AndroidBackupPreferences
import org.fcitx.fcitx5.android.data.backup.AndroidBackupRestoreRules
import org.fcitx.fcitx5.android.data.backup.BackupPreferenceRules
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeySoundsTest {
    @Test fun tenTonesHaveStableIdsAndDistinctResources() {
        val tones = KeySound.entries
        assertEquals(listOf("system", "adelie", "recent/pressSoft", "pool/tap/36", "pool/unsorted/173",
            "pool/tap/19", "core/tap", "seed-f/thock-switch", "core/radio", "core/sync"), tones.map { it.id })
        assertEquals(10, KeySound.validIds.size)
        assertEquals(10, tones.distinctBy { it.icon }.size)
        assertEquals(10, tones.distinctBy { it.name }.size)
        assertEquals(10, tones.distinctBy { it.resource }.size)
        assertEquals(0, KeySound.SYSTEM.resource)
        assertTrue(tones.drop(1).all { it.resource != 0 })
    }

    @Test fun themeOnlySuppliesTheDefaultUntilAToneIsChosen() {
        for (saved in listOf("", "unknown", "pool/error/1", "pool/transition/11", "core/key-press", "core/checkbox")) {
            assertEquals(KeySound.ADELIE, KeySound.resolve(saved, penguin = true))
            assertEquals(KeySound.SYSTEM, KeySound.resolve(saved, penguin = false))
        }
        for (tone in KeySound.entries) {
            assertEquals(tone, KeySound.resolve(tone.id, penguin = true))
            assertEquals(tone, KeySound.resolve(tone.id, penguin = false))
        }
    }

    @Test fun backupKeepsExplicitTonesAndSkipsInvalidValuesIndependentlyOfVolume() {
        val store = MemoryPreferences("vivo_keypress_workaround" to false, "button_sound_volume" to 55)
        val keyboard = AppPrefs(store.shared).keyboard
        val registered = AndroidBackupPreferences.portablePreferences(listOf(keyboard))
        val rules = AndroidBackupRestoreRules.rules(registered, keyboard.managedPreferencesUi)
        fun roundTrip(): Map<String, Any> {
            val bytes = AndroidBackupPreferences.capture(registered) { MemoryPreferences().shared }
            return BackupPreferenceRules.decode(bytes, rules, skipUnknown = true).getValue("default")
        }
        val volume = mapOf("button_sound_volume" to 55)
        assertEquals(volume, roundTrip())
        for (tone in KeySound.entries) {
            keyboard.keySound.setValue(tone.id)
            assertEquals(volume + (KeySound.PREFERENCE to tone.id), roundTrip())
        }
        for (invalid in listOf("", "retired", "core/checkbox", true, 2)) {
            store.values[KeySound.PREFERENCE] = invalid
            assertEquals(volume, roundTrip())
        }
    }
}
