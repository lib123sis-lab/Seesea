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
    @Test fun extrasValidateRealModeAndOrderFormatsAndExcludeRetiredSettings() {
        val rules = AndroidBackupRestoreRules.rules(emptyList(), emptyList())
        assertEquals(AndroidBackupPreferences.extraKeys, rules.filterKeys { it != "default" }.mapValues { it.value.keys })
        decoded(mapOf("input-tools" to mapOf("mode" to "HANDWRITING"),
            "input-toolbar" to mapOf("order" to "[\"translation\",\"clipboard\"]", "hidden" to setOf("voice"))), rules)
        rejects { decoded(mapOf("input-tools" to mapOf("mode" to "UNKNOWN")), rules) }
        assertFalse("handwriting-pause-ms" in rules.getValue("input-tools"))
        rejects { decoded(mapOf("input-toolbar" to mapOf("order" to "[1]")), rules) }
        rejects { decoded(mapOf("input-toolbar" to mapOf("order" to "[\"voice\",\"voice\"]")), rules) }
        assertFalse(rules.containsKey("deepl-settings"))
        assertFalse(rules.containsKey("clipboard-sync"))
    }
    @Test fun numericSettingsWithoutVerifiedUiBoundsAreRejected() {
        rejects { AndroidBackupRestoreRules.rules(listOf(ManagedPreference.PInt(store, "unbounded", 16)), emptyList()) }
        rejects { AndroidBackupRestoreRules.rules(listOf(ManagedPreference.PFloat(store, "unbounded-float", 1f)), emptyList()) }
    }
    @Test fun hiddenLayoutLimitsAgreeWithTheToolbarImporter() {
        val rules = AndroidBackupRestoreRules.rules(emptyList(), emptyList())
        val ids = (1..128).map { "tool$it" }.toSet()
        decoded(mapOf("input-toolbar" to mapOf("hidden" to ids)), rules)
        rejects { decoded(mapOf("input-toolbar" to mapOf("hidden" to (ids + "overflow"))), rules) }
    }
    @Test fun disabledProvidersAndInvalidSiblingEntriesDoNotBlockCurrentSettings() {
        val rules = AndroidBackupRestoreRules.rules(listOf(ManagedPreference.PBool(store, "enabled", false)), emptyList())
        assertFalse("toolbar-visibility-v1" in rules)
        assertFalse("handwriting-menu" in rules)
        val raw = """{"schemaVersion":1,"entries":[
          {"store":"default","key":"enabled","type":"boolean","value":"true"},
          {"store":"default","key":"api-token","type":"string","value":"ignored"},
          {"store":"input-tools","key":"handwriting-pause-ms","type":"long","value":"1800"},
          {"store":"input-tools","key":"nine_key_expanded_density","type":"string","value":"comfortable"},
          {"store":"input-tools","key":"mode","type":"string","value":"RETIRED"},
          {"store":"input-toolbar","key":"lift-portrait","type":"integer","value":"9999"},
          {"store":"input-toolbar","key":"grid-order","type":"string","value":"broken"},
          {"store":"input-toolbar","key":"autoAfterCommit","type":"boolean","value":"false"},
          {"store":"input-toolbar","key":"lift-landscape","type":"integer","value":"invalid"},
          {"store":"input-toolbar","key":"order","type":"string","value":"[]"},
          {"store":"input-toolbar","key":"order","type":"string","value":"[]"},
          {"store":"input-toolbar","key":"hidden","type":"invalid","value":{}},
          {"store":"typing-controls","key":"filter","type":"future","value":"new"},
          {"store":"typing-controls","key":"density","type":"string","value":"comfortable"},
          {"store":"candidate_enhancements","key":"chip_density","type":"string","value":"compact"}
        ]}""".toByteArray()
        val admitted = BackupPreferenceRules.decode(raw, rules, skipUnknown = true)
        assertEquals(mapOf("default" to mapOf("enabled" to true), "input-toolbar" to mapOf("autoAfterCommit" to false)), admitted)
        rejects { BackupPreferenceRules.decode(raw, rules) }
    }

    @Test fun oldActionsAreRemovedIndividuallyWithoutClearingCurrentBindings() {
        val ok = """["bar","dots","TAP","tool","voice"]"""
        val retired = """["bar","dots","HOLD","tool","pair"]"""
        val unknown = """["bar","dots","UP","tool","not-registered"]"""
        fun custom(raw: String): String {
            val source = mapOf("key_customizations" to mapOf("entries" to raw))
            val bytes = BackupPreferenceValues.encode(source, source.mapValues { it.value.keys })
            return AndroidToolbarSettingsRestore.plan(bytes, customOnly = true)
                .values.getValue("key_customizations").getValue("entries") as String
        }
        assertEquals("v2\n[$ok]", custom("v2\n[$retired,$unknown,$ok]"))
        rejects { custom("v2\n[$retired,$unknown]") }
        rejects { custom("v2\n[]") }
        val old = custom("a\t\ta:voice\nb\t\ta:retired")
        assertTrue(old.contains("voice"))
        assertFalse(old.contains("retired"))
    }

    @Test fun unknownToolbarItemsNeverReplaceValidLayoutWithAnEmptyOrder() {
        val source = mapOf("input-toolbar" to mapOf("order" to "[\"obsolete\"]",
            "grid-order" to "[\"voice\",\"removed\",\"manager\"]", "hidden" to setOf("voice", "removed")))
        val bytes = BackupPreferenceValues.encode(source, source.mapValues { it.value.keys })
        val restored = AndroidToolbarSettingsRestore.plan(bytes).values.getValue("input-toolbar")
        assertFalse("order" in restored)
        assertEquals("[\"voice\",\"manager\"]", restored["grid-order"])
        assertEquals(setOf("voice"), restored["hidden"])
    }

    @Test fun legacyHoldFlagsDoNotReplaceCurrentGesturesButLayoutPairStillImports() {
        val source = mapOf("key_customizations" to mapOf("hold_more" to "voice", "layout_pair" to "pinyin_9,wubi"))
        val bytes = BackupPreferenceValues.encode(source, source.mapValues { it.value.keys })
        val restored = AndroidToolbarSettingsRestore.plan(bytes, customOnly = true).values
        assertEquals(mapOf("layout_pair" to "pinyin_9,wubi"), restored["key_customizations"])
        assertFalse("hold_more" in AndroidBackupPreferences.extraKeys.getValue("key_customizations"))
    }
}
