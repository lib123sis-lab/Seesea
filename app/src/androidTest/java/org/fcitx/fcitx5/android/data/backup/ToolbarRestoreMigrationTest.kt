// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.theme.IsolatedCandidateTestContext
import org.fcitx.fcitx5.android.data.keycustom.HandleMode
import org.fcitx.fcitx5.android.data.keycustom.KeyBindings
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.fcitx.fcitx5.android.input.toolbar.ToolbarLayout
import org.fcitx.fcitx5.android.input.toolbar.ToolbarPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Real target-UID preferences and restore transaction, isolated from the user's toolbar. */
class ToolbarRestoreMigrationTest {
    @Test fun handleModesRoundTripAndMissingLegacyFieldsPreserveCurrentChoices() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = IsolatedCandidateTestContext(instrument.targetContext)
        val upper = KeyRef("bar", "heightHandle")
        val lower = KeyRef("bar", "liftHandle")
        val name = "key_customizations"
        try {
            assertEquals(HandleMode.ENABLED, KeyBindings.handleMode(context, upper))
            assertEquals(HandleMode.ENABLED, KeyBindings.handleMode(context, lower))
            assertFalse(KeyBindings.setHandleMode(context, KeyRef("bar", "entries"), HandleMode.OFF))
            assertTrue(KeyBindings.setHandleMode(context, upper, HandleMode.HIDDEN))
            assertTrue(KeyBindings.setHandleMode(context, lower, HandleMode.OFF))
            val bytes = AndroidBackupPreferences.capture(emptyList()) {
                context.getSharedPreferences(it, Context.MODE_PRIVATE)
            }
            val values = BackupPreferenceRules.decode(bytes,
                mapOf(name to AndroidToolbarSettingsRestore.customRules), skipUnknown = true)
            assertTrue(context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit())
            instrument.runOnMainSync {
                assertEquals(2, AndroidToolbarSettingsRestore.apply(context, AndroidToolbarSettingsRestore.Plan(values)))
            }
            assertEquals(HandleMode.HIDDEN, KeyBindings.handleMode(context, upper))
            assertEquals(HandleMode.OFF, KeyBindings.handleMode(context, lower))
            instrument.runOnMainSync {
                val oldBackup = mapOf(name to mapOf("entries" to "a\t甲,乙\tt:测试"))
                assertEquals(1, AndroidToolbarSettingsRestore.apply(context, AndroidToolbarSettingsRestore.Plan(oldBackup)))
            }
            assertEquals(HandleMode.HIDDEN, KeyBindings.handleMode(context, upper))
            assertEquals(HandleMode.OFF, KeyBindings.handleMode(context, lower))
        } finally {
            context.close()
        }
    }

    @Test fun customKeysRoundTrip() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = IsolatedCandidateTestContext(instrument.targetContext)
        try {
            val name = "key_customizations"
            val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            val entries = "a\t甲,乙\tt:测试\nb\t\ta:voice"
            assertTrue(prefs.edit().putString("entries", entries).commit())
            val bytes = AndroidBackupPreferences.capture(emptyList()) {
                context.getSharedPreferences(it, Context.MODE_PRIVATE)
            }
            val values = BackupPreferenceRules.decode(bytes,
                mapOf(name to AndroidToolbarSettingsRestore.customRules), skipUnknown = true)
            assertTrue(prefs.edit().clear().commit())
            instrument.runOnMainSync {
                assertEquals(1, AndroidToolbarSettingsRestore.apply(context, AndroidToolbarSettingsRestore.Plan(values)))
            }
            assertEquals(entries, prefs.getString("entries", null))
            assertEquals(2, org.fcitx.fcitx5.android.data.keycustom.KeyCustomStore.load(context).size)
        } finally { context.close() }
    }
    @Test fun restoredLayoutSurvivesFirstToolbarRead() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = IsolatedCandidateTestContext(instrumentation.targetContext)
        try {
            instrumentation.runOnMainSync {
                val values = mapOf<String, Any>(
                    "order" to "[\"voice\",\"clipboard\",\"layout\"]",
                    "grid-order" to "[\"penguin\",\"calculator\",\"link\",\"manager\"]",
                    "hidden" to setOf("voice"),
                    "grid-hidden" to setOf("calculator"),
                    "autoAfterCommit" to false,
                )
                val prefs = context.getSharedPreferences("input-toolbar", Context.MODE_PRIVATE)
                assertFalse(prefs.contains("layout-v2"))
                val count = AndroidToolbarSettingsRestore.apply(
                    context, AndroidToolbarSettingsRestore.Plan(mapOf("input-toolbar" to values))
                )
                assertEquals(values.size, count)
                assertEquals(listOf("voice", "clipboard", "layout"), ToolbarPreferences.mainOrder(context))
                assertEquals(listOf("penguin", "calculator", "link", "manager"), ToolbarPreferences.gridOrder(context))
                assertEquals(setOf("voice"), ToolbarPreferences.hidden(context))
                assertEquals(setOf("calculator"), ToolbarPreferences.gridHidden(context))
                assertFalse(ToolbarPreferences.autoAfterCommit(context))
                assertTrue(prefs.getBoolean("layout-v2", false))
                assertTrue(prefs.getBoolean("hy-tool", false))
                assertTrue("translation" in ToolbarPreferences.visibleGrid(context, listOf("translation")))
                assertEquals(listOf("voice", "clipboard", "layout"), ToolbarPreferences.mainOrder(context))
            }
        } finally {
            context.close()
        }
    }

    @Test fun restoringOnlyAutoAfterCommitDoesNotSkipLegacyMigration() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = IsolatedCandidateTestContext(instrumentation.targetContext)
        try {
            instrumentation.runOnMainSync {
                val prefs = context.getSharedPreferences("input-toolbar", Context.MODE_PRIVATE)
                prefs.edit().putString("order", "[\"voice\"]").commit()
                assertEquals(1, AndroidToolbarSettingsRestore.apply(context,
                    AndroidToolbarSettingsRestore.Plan(mapOf("input-toolbar" to mapOf("autoAfterCommit" to false)))))
                assertFalse(prefs.contains("layout-v2"))
                assertEquals(ToolbarLayout.MAIN_DEFAULT, ToolbarPreferences.mainOrder(context))
                assertFalse(ToolbarPreferences.autoAfterCommit(context))
            }
        } finally {
            context.close()
        }
    }

    @Test fun restoringLegacyVisibilityDoesNotAlterCurrentToolbarOrFillMissingKeys() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = IsolatedCandidateTestContext(instrumentation.targetContext)
        try {
            instrumentation.runOnMainSync {
                val current = context.getSharedPreferences("input-toolbar", Context.MODE_PRIVATE)
                val legacy = context.getSharedPreferences("toolbar-visibility-v1", Context.MODE_PRIVATE)
                assertTrue(current.edit().putString("order", "[\"voice\"]").commit())
                assertTrue(legacy.edit().putBoolean("Calculator", true).commit())
                val values = mapOf("toolbar-visibility-v1" to mapOf("Penguin" to false),
                    "input-toolbar" to mapOf("autoAfterCommit" to false, "order" to "[\"retired\"]"))
                val bytes = BackupPreferenceValues.encode(values, values.mapValues { it.value.keys })
                assertEquals(1, AndroidToolbarSettingsRestore.apply(context, AndroidToolbarSettingsRestore.plan(bytes)))
                assertFalse(current.getBoolean("autoAfterCommit", true))
                assertEquals(mapOf("Calculator" to true), legacy.all)
                assertEquals("[\"voice\"]", current.getString("order", null))
                assertFalse(current.contains("layout-v2"))
            }
        } finally {
            context.close()
        }
    }
}
