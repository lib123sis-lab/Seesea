// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.backup

import org.fcitx.fcitx5.android.data.backup.*
import org.junit.Assert.*
import org.junit.Test

class KeyboardSettingsRestoreTest {
    private val rules = mapOf("default" to mapOf(
        "height" to BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.INTEGER, integerRange = 100L..500L),
        "vibrate" to BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.BOOLEAN),
        "theme" to BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING)))
    private val keys = setOf("height", "vibrate")
    private fun plan(values: Map<String, Any>) = KeyboardSettingsRestore.decode(
        BackupPreferenceValues.encode(mapOf("default" to values), rules.mapValues { it.value.keys }), rules, keys)
    private class Store : ToolbarSettingsRestore.Store {
        val values = mutableMapOf<String, Any>("height" to 200, "theme" to "keep")
        var snapshot: ByteArray? = null
        var fail = false
        var failSnapshot = false
        override fun read(keys: Set<String>) = values.filterKeys { it in keys }
        override fun saveRollback(bytes: ByteArray) { check(!failSnapshot); snapshot = bytes }
        override fun commit(changes: Map<String, Any?>): Boolean {
            changes.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
            if (fail) { fail = false; return false }
            return true
        }
    }
    @Test fun mergesOnlyPresentKeysAndExcludesTheme() {
        val store = Store()
        assertEquals(1, KeyboardSettingsRestore.apply(plan(mapOf("vibrate" to true, "theme" to "ignore")), store))
        assertEquals(200, store.values["height"])
        assertEquals("keep", store.values["theme"])
        assertEquals(true, store.values["vibrate"])
        assertEquals(mapOf("vibrate" to null), KeyboardSettingsRestore.readRollback(requireNotNull(store.snapshot), keys))
    }
    @Test fun failedLayoutSelectionRollsBackTheWholeInputGroupAndPreservesUnrelatedKeys() {
        val defaults = Store()
        val tools = Store().apply { values["emoji-recommend-enabled"] = true }
        val modes = Store().apply { values["current"] = "pinyin_26" }
        val original = listOf(defaults, tools, modes).map { it.values.toMap() }
        val metadata = AndroidBackupRestoreRules.rules(emptyList(), emptyList()) + rules
        val bytes = BackupPreferenceValues.encode(mapOf("default" to mapOf("height" to 300, "vibrate" to true),
            "input-tools" to mapOf("mode" to "HANDWRITING")),
            metadata.mapValues { it.value.keys })
        val incoming = KeyboardSettingsRestore.decode(bytes, metadata, keys)
        var selected = false
        try {
            KeyboardSettingsRestore.apply(incoming, defaults, mapOf("input-tools" to tools, "modes" to modes),
                mapOf("input-tools" to mapOf("emoji-recommend-enabled" to false)),
                mapOf("input-tools" to setOf("mode"), "modes" to setOf("current", "enabled"))) {
                selected = true
                assertEquals(300, defaults.values["height"])
                assertEquals(false, tools.values["emoji-recommend-enabled"])
                modes.values["enabled"] = "pinyin_26,handwriting"
                modes.values["current"] = "handwriting"
                tools.values["mode"] = "HANDWRITING"
                false
            }
            fail("failed layout selection was accepted")
        } catch (failure: KeyboardSettingsRestore.Failure) { assertTrue(failure.rolledBack) }
        assertTrue(selected)
        assertEquals(original, listOf(defaults.values, tools.values, modes.values))
    }
    @Test fun missingModeIsNotTheSameAsRestoringLegacyNineKeyInheritance() {
        fun edits(vararg values: Pair<String, Any>) = BackupTypingControls.inputWrites(
            mapOf("typo_pairs" to 7, *values)).getValue("candidate_enhancements")
        val inherit = BackupTypingControls.INHERIT_NINE to true
        assertFalse("typo_fuzzy_mode" in edits())
        assertTrue("typo_fuzzy_mode" in edits(inherit))
        assertNull(edits(inherit)["typo_fuzzy_mode"])
        assertEquals(2, edits(inherit, "typo_fuzzy_mode" to 2)["typo_fuzzy_mode"])
        assertEquals(0, edits(inherit, "neighbor" to false)["typo_fuzzy_mode"])
    }
    @Test fun retiredDensityIsSkippedWithoutLosingCorrectionChoices() {
        val legacy = mapOf("density" to "comfortable", "neighbor" to false, "typo_pairs" to 7, "typo_near" to true)
        val source = mapOf(BackupTypingControls.STORE to legacy, "candidate_enhancements" to mapOf("chip_density" to "compact"))
        val archive = BackupPreferenceValues.encode(source, source.mapValues { it.value.keys })
        val rules = mapOf(BackupTypingControls.STORE to BackupTypingControls.rules)
        val decoded = BackupPreferenceRules.decode(archive, rules, skipUnknown = true)
        assertEquals(mapOf(BackupTypingControls.STORE to legacy.minus("density")), decoded)
        assertFalse(BackupTypingControls.hasInput(mapOf("density" to "compact")))
        val settings = BackupTypingControls.inputWrites(decoded.getValue(BackupTypingControls.STORE))
        assertEquals(settings, BackupTypingControls.inputWrites(legacy))
        val edits = settings.getValue("candidate_enhancements")
        assertFalse("chip_density" in edits)
        assertEquals(false, edits["typo_near"])
        assertEquals(0, edits["typo_fuzzy_mode"])
        assertEquals(7, edits["typo_pairs"])
    }
    @Test fun writeFailureRestoresMissingAndExistingKeys() {
        val store = Store().apply { fail = true }
        try { KeyboardSettingsRestore.apply(plan(mapOf("height" to 300, "vibrate" to true)), store); fail() }
        catch (e: KeyboardSettingsRestore.Failure) { assertTrue(e.rolledBack) }
        assertEquals(mapOf("height" to 200, "theme" to "keep"), store.values)
    }
    @Test fun snapshotFailureDoesNotWriteAndInvalidValuesAreRejected() {
        val store = Store().apply { failSnapshot = true }
        try { KeyboardSettingsRestore.apply(plan(mapOf("height" to 300)), store); fail() }
        catch (e: KeyboardSettingsRestore.Failure) { assertTrue(e.rolledBack) }
        assertEquals(200, store.values["height"])
        for (values in listOf(mapOf("height" to 1), mapOf("height" to "300"), mapOf("theme" to "only"))) {
            try { plan(values); fail() } catch (_: IllegalArgumentException) { }
        }
    }
}
