// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.backup

import android.content.SharedPreferences
import org.fcitx.fcitx5.android.data.backup.*
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceUi
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy

class AndroidBackupRestoreRulesTest {
    private val store = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader,
        arrayOf(SharedPreferences::class.java)) { _, method, _ -> error("metadata validation must not access preferences: ${method.name}") } as SharedPreferences
    private fun decoded(values: Map<String, Map<String, Any>>, rules: Map<String, Map<String, BackupPreferenceRules.Rule>>) =
        BackupPreferenceRules.decode(BackupPreferenceValues.encode(values, rules.mapValues { it.value.keys }), rules)
    private fun rejects(block: () -> Unit) { try { block(); fail("expected rejection") } catch (_: IllegalArgumentException) {} }

    @Test fun metadataDefinesExpectedTypesWithoutReadingOrWritingAnyValue() {
        val registered = listOf(ManagedPreference.PBool(store, "enabled", true), ManagedPreference.PInt(store, "size", 16))
        val rules = AndroidBackupRestoreRules.rules(registered, listOf(ManagedPreferenceUi.SeekBarInt(0, "size", 16, 8, 128)))
        assertEquals(setOf("enabled", "size"), rules.getValue("default").keys)
        assertEquals(16, decoded(mapOf("default" to mapOf("enabled" to true, "size" to 16)), rules).getValue("default").getValue("size"))
        rejects { decoded(mapOf("default" to mapOf("enabled" to "true")), rules) }
    }
    @Test fun numericUiRangesRetainAutomaticDefaultSentinelsAndBothTwinKeys() {
        val registered = listOf(ManagedPreference.PInt(store, "radius", 0), ManagedPreference.PInt(store, "left", -1), ManagedPreference.PInt(store, "right", -1))
        val ui = listOf(ManagedPreferenceUi.SeekBarInt(0, "radius", 0, 8, 28, defaultLabel = 0),
            ManagedPreferenceUi.TwinSeekBarInt(0, 0, "left", -1, 0, "right", -1, 0, 20, defaultLabel = 0))
        val rules = AndroidBackupRestoreRules.rules(registered, ui)
        decoded(mapOf("default" to mapOf("radius" to 0, "left" to -1, "right" to 20)), rules)
        rejects { decoded(mapOf("default" to mapOf("radius" to 7)), rules) }
        rejects { decoded(mapOf("default" to mapOf("right" to 21)), rules) }
    }
    @Test fun stringListUsesTheExistingCodecAndItsActualEntryValues() {
        val codec = object : ManagedPreference.StringLikeCodec<String> { override fun decode(raw: String) = raw.takeIf { it in listOf("Auto", "Light", "Dark") } }
        val preference = ManagedPreference.PStringLike(store, "appearance", "Auto", codec)
        val ui = ManagedPreferenceUi.StringList(0, "appearance", "Auto", codec, listOf("Auto", "Light", "Dark"), listOf(0, 0, 0))
        val rules = AndroidBackupRestoreRules.rules(listOf(preference), listOf(ui))
        decoded(mapOf("default" to mapOf("appearance" to "Dark")), rules)
        rejects { decoded(mapOf("default" to mapOf("appearance" to "Unrecognized")), rules) }
    }
    @Test fun extrasValidateRealModePauseAndOrderFormatsAndExcludeConsentOrKeys() {
        val rules = AndroidBackupRestoreRules.rules(emptyList(), emptyList())
        assertEquals(AndroidBackupPreferences.extraKeys, rules.filterKeys { it != "default" }.mapValues { it.value.keys })
        decoded(mapOf("input-tools" to mapOf("mode" to "HANDWRITING", "handwriting-pause-ms" to 1100L),
            "input-toolbar" to mapOf("order" to "[\"translation\",\"clipboard\"]", "hidden" to setOf("voice"))), rules)
        rejects { decoded(mapOf("input-tools" to mapOf("mode" to "UNKNOWN")), rules) }
        rejects { decoded(mapOf("input-tools" to mapOf("handwriting-pause-ms" to 3001L)), rules) }
        rejects { decoded(mapOf("input-toolbar" to mapOf("order" to "[1]")), rules) }
        rejects { decoded(mapOf("input-toolbar" to mapOf("order" to "[\"voice\",\"voice\"]")), rules) }
        assertFalse(rules.containsKey("deepl-settings"))
        assertFalse(rules.containsKey("clipboard-sync"))
    }
    @Test fun numericSettingsWithoutVerifiedUiBoundsAreRejected() {
        rejects { AndroidBackupRestoreRules.rules(listOf(ManagedPreference.PInt(store, "unbounded", 16)), emptyList()) }
        rejects { AndroidBackupRestoreRules.rules(listOf(ManagedPreference.PFloat(store, "unbounded-float", 1f)), emptyList()) }
    }
    @Test fun legacyToolbarVisibilityKeepsHistoricalBooleanKeysAndAllowsMissingFields() {
        val rules = AndroidBackupRestoreRules.rules(emptyList(), emptyList())
        val legacy = "toolbar-visibility-v1"
        assertEquals(setOf("Penguin", "Clipboard", "Calculator", "Voice"), rules.getValue(legacy).keys)
        val values = mapOf("Penguin" to false, "Clipboard" to true, "Voice" to false)
        assertEquals(values, decoded(mapOf(legacy to values), rules).getValue(legacy))
        rejects { decoded(mapOf(legacy to mapOf("Voice" to "false")), rules) }
    }
}
