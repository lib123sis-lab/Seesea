// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.backup

import org.fcitx.fcitx5.android.data.backup.*
import org.junit.Assert.*
import org.junit.Test

class ToolbarSettingsRestoreTest {
    private val allowed = mapOf("input-toolbar" to (ToolbarSettingsRestore.liftRules.keys + setOf("order", "grid-order", "hidden", "grid-hidden", "autoAfterCommit")),
        "other" to setOf("untouched"))
    private fun plan(values: Map<String, Any>) = ToolbarSettingsRestore.decode(
        BackupPreferenceValues.encode(mapOf("input-toolbar" to values, "other" to mapOf("untouched" to "SYNTHETIC")), allowed), allowed)
    @Test fun mergedShortcutAndBothInkSurfacesRoundTripWithoutAnEnabledList() {
        val source = mapOf("input-toolbar" to mapOf("lift-left" to "ink-mode"),
            "key_customizations" to mapOf("layout_pair" to "ink-keys,handwriting"))
        val bytes = BackupPreferenceValues.encode(source, source.mapValues { it.value.keys })
        val values = AndroidToolbarSettingsRestore.plan(bytes, customOnly = true).values
        assertEquals("layout", values["input-toolbar"]?.get("lift-left"))
        assertEquals("ink-keys,handwriting", values["key_customizations"]?.get("layout_pair"))
    }
    @Test fun compactKeyboardSurvivesBothToolbarAndShortcutRestore() {
        val settings = mapOf("lift-left" to "compact-keyboard", "ink-center" to "compact-keyboard",
            "grid-order" to """["compact-keyboard","manager"]""", "grid-hidden" to setOf("compact-keyboard"))
        assertEquals(settings, plan(settings).values)
        val entries = mapOf("input-toolbar" to settings)
        val raw = BackupPreferenceValues.encode(entries, allowed)
        val layout = AndroidToolbarSettingsRestore.plan(raw).values.getValue("input-toolbar")
        val bindings = AndroidToolbarSettingsRestore.plan(raw, customOnly = true).values.getValue("input-toolbar")
        assertEquals(setOf("grid-order", "grid-hidden"), layout.keys)
        assertEquals(setOf("ink-center", "lift-left"), bindings.keys)
        assertEquals(settings, layout + bindings)
    }
    @Test fun liftShortcutsUseOnlyToolbarActionsAndBoundedHeights() {
        val settings = mapOf("lift-left" to "settings", "lift-right" to "system-settings",
            "ink-center" to "night", "order" to """["layout","night"]""",
            "grid-order" to """["system-settings","manager"]""", "grid-hidden" to setOf("system-settings"))
        assertEquals(settings, plan(settings).values)
        val values = mapOf("lift-left" to "translation", "lift-right" to "layout",
            "lift-portrait" to 48, "lift-landscape" to 32)
        assertEquals(values, plan(values).values)
        assertTrue(runCatching { plan(mapOf("lift-left" to "globe")) }.isFailure)
        val raised = mapOf("lift-portrait" to 80, "lift-landscape" to 48)
        assertEquals(raised, plan(raised).values)
        assertTrue(runCatching { plan(mapOf("lift-landscape" to 49)) }.isFailure)
        assertTrue(runCatching { plan(mapOf("lift-portrait" to 81)) }.isFailure)
    }

    private class Store : ToolbarSettingsRestore.Store {
        val values = mutableMapOf<String, Any>("order" to "[\"clipboard\"]", "unrelated" to "keep")
        val writes = mutableListOf<Map<String, Any?>>()
        var saved: ByteArray? = null
        var failSnapshot = false
        var failWrites = 0
        var snapshotHook: (() -> Unit)? = null
        override fun read(keys: Set<String>) = values.filterKeys { it in keys }
        override fun saveRollback(bytes: ByteArray) { check(!failSnapshot); saved = bytes; snapshotHook?.invoke() }
        override fun commit(changes: Map<String, Any?>): Boolean {
            writes.add(changes.toMap())
            changes.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
            if (failWrites > 0) { failWrites--; return false }
            return true
        }
    }
    @Test fun restoresOnlyExplicitToolbarKeysAndRetainsDisabledOrdering() {
        val store = Store()
        val result = ToolbarSettingsRestore.apply(plan(mapOf("order" to "[\"voice\",\"clipboard\"]",
            "hidden" to setOf("voice"), "autoAfterCommit" to false)), store)
        assertEquals(3, result)
        assertEquals("[\"voice\",\"clipboard\"]", store.values["order"])
        assertEquals(setOf("voice"), store.values["hidden"])
        assertEquals(false, store.values["autoAfterCommit"])
        assertEquals("keep", store.values["unrelated"])
        assertFalse(store.values.containsKey("untouched"))
        assertEquals(1, store.writes.size)
        assertNotNull(store.saved)
    }
    @Test fun omittedOldKeysAreNotResetAndMainAndMoreRemainIndependent() {
        val store = Store()
        ToolbarSettingsRestore.apply(plan(mapOf("grid-order" to "[\"translation\",\"manager\"]")), store)
        assertEquals("[\"clipboard\"]", store.values["order"])
        assertEquals("[\"translation\",\"manager\"]", store.values["grid-order"])
    }
    @Test fun invalidTypesDuplicateIdsAndFixedHiddenEntriesAreRejectedBeforeWrites() {
        for (values in listOf(mapOf("order" to true), mapOf("order" to "[\"voice\",\"voice\"]"),
            mapOf("hidden" to setOf("more")), mapOf("grid-hidden" to setOf("manager")),
            mapOf("autoAfterCommit" to "false"), mapOf("order" to "[1]"))) {
            try { plan(values); fail("invalid plan accepted") } catch (_: IllegalArgumentException) { }
        }
    }
    @Test fun snapshotFailureDoesNotWriteAndFailureDoesNotExposeInput() {
        val store = Store().apply { failSnapshot = true }
        try { ToolbarSettingsRestore.apply(plan(mapOf("hidden" to setOf("voice"))), store); fail() }
        catch (e: ToolbarSettingsRestore.Failure) { assertTrue(e.rolledBack); assertFalse(e.message!!.contains("SYNTHETIC")) }
        assertTrue(store.writes.isEmpty())
    }
    @Test fun failedCommitRestoresValuesAndRemovesPreviouslyAbsentKeys() {
        val store = Store().apply { failWrites = 1 }
        try { ToolbarSettingsRestore.apply(plan(mapOf("order" to "[\"voice\"]", "hidden" to setOf("voice"))), store); fail() }
        catch (e: ToolbarSettingsRestore.Failure) { assertTrue(e.rolledBack) }
        assertEquals("[\"clipboard\"]", store.values["order"])
        assertFalse(store.values.containsKey("hidden"))
        assertEquals("keep", store.values["unrelated"])
        assertEquals(2, store.writes.size)
    }
    @Test fun rollbackFailureIsReportedAndDoesNotClaimRecovery() {
        val store = Store().apply { failWrites = 2 }
        try { ToolbarSettingsRestore.apply(plan(mapOf("hidden" to setOf("voice"))), store); fail() }
        catch (e: ToolbarSettingsRestore.Failure) { assertFalse(e.rolledBack) }
    }
    @Test fun rollbackSnapshotContainsOnlyAffectedKeysAndPreservesAbsence() {
        val store = Store()
        ToolbarSettingsRestore.apply(plan(mapOf("order" to "[\"voice\"]", "hidden" to setOf("voice"))), store)
        val snapshot = ToolbarSettingsRestore.readRollback(requireNotNull(store.saved))
        assertEquals("[\"clipboard\"]", snapshot["order"])
        assertTrue(snapshot.containsKey("hidden")); assertNull(snapshot["hidden"])
        assertFalse(snapshot.containsKey("unrelated"))
    }
    @Test fun backupWithoutToolbarValuesDoesNotResetCurrentConfiguration() {
        try { plan(emptyMap()); fail() } catch (_: IllegalArgumentException) { }
    }
    @Test fun forgedSameModulePlanCannotBypassValidation() {
        val store = Store()
        try {
            ToolbarSettingsRestore.apply(ToolbarSettingsRestore.Plan(mapOf("hidden" to setOf("more"))), store)
            fail("forged plan applied")
        } catch (_: IllegalArgumentException) { }
        assertTrue(store.writes.isEmpty()); assertNull(store.saved)
    }
    @Test fun validatedPlanCollectionsCannotBeMutatedAfterReview() {
        val accepted = plan(mapOf("hidden" to setOf("voice")))
        try { (accepted.values as MutableMap)["order"] = "[]"; fail("mutable plan") }
        catch (_: UnsupportedOperationException) { }
        try { (accepted.values["hidden"] as MutableSet<String>).add("more"); fail("mutable set") }
        catch (_: UnsupportedOperationException) { }
    }
    @Test fun concurrentSettingChangeDuringSnapshotIsNotOverwrittenOrRolledBack() {
        val store = Store().apply { snapshotHook = { values["order"] = "[\"calculator\"]" } }
        try { ToolbarSettingsRestore.apply(plan(mapOf("order" to "[\"voice\"]")), store); fail() }
        catch (e: ToolbarSettingsRestore.Failure) { assertTrue(e.rolledBack) }
        assertTrue(store.writes.isEmpty()); assertEquals("[\"calculator\"]", store.values["order"])
    }
}
