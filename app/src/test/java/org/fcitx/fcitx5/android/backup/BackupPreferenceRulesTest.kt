// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.backup

import org.fcitx.fcitx5.android.data.backup.BackupPreferenceRules
import org.fcitx.fcitx5.android.data.backup.BackupPreferenceValues
import org.junit.Assert.*
import org.junit.Test

class BackupPreferenceRulesTest {
    private fun decode(value: Any, rule: BackupPreferenceRules.Rule): Any {
        val bytes = BackupPreferenceValues.encode(mapOf("ui" to mapOf("key" to value)), mapOf("ui" to setOf("key")))
        return BackupPreferenceRules.decode(bytes, mapOf("ui" to mapOf("key" to rule))).getValue("ui").getValue("key")
    }
    private fun rejects(block: () -> Unit) {
        try { block(); fail("expected incompatible preference rejection") } catch (_: IllegalArgumentException) { }
    }
    @Test fun storedTypeMustMatchTheActualSettingType() {
        rejects { decode("true", BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.BOOLEAN)) }
        rejects { decode(42L, BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.INTEGER)) }
        rejects { decode(42, BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.LONG)) }
        rejects { decode(true, BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING)) }
        rejects { decode("[\"a\"]", BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING_SET)) }
    }
    @Test fun integerAndLongRangesAreInclusiveAndDoNotClampBadValues() {
        val radius = BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.INTEGER, integerRange = 8L..28L)
        assertEquals(8, decode(8, radius)); assertEquals(28, decode(28, radius))
        rejects { decode(7, radius) }; rejects { decode(29, radius) }
        val pause = BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.LONG, integerRange = 700L..3000L)
        assertEquals(1100L, decode(1100L, pause)); rejects { decode(Long.MAX_VALUE, pause) }
    }
    @Test fun enumAndStringSetChoicesAreCheckedBeforeRestore() {
        val appearance = BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING, choices = setOf("Auto", "Light", "Dark"))
        assertEquals("Auto", decode("Auto", appearance)); rejects { decode("Unknown", appearance) }
        val tools = BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING_SET, choices = setOf("voice", "translation"))
        assertEquals(setOf("voice"), decode(setOf("voice"), tools)); rejects { decode(setOf("unknown"), tools) }
    }
    @Test fun floatBoundsAndStringLengthAreChecked() {
        val number = BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.FLOAT, floatRange = 0f..1f)
        assertEquals(0.25f, decode(0.25f, number)); rejects { decode(1.5f, number) }
        val name = BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING, maxStringLength = 4)
        assertEquals("小企鹅", decode("小企鹅", name)); rejects { decode("12345", name) }
    }
    @Test fun validationErrorDoesNotIncludeTheStoredValueAndDoesNotMutateInput() {
        val secret = "SYNTHETIC_PRIVATE_VALUE"
        val bytes = BackupPreferenceValues.encode(mapOf("ui" to mapOf("key" to secret)), mapOf("ui" to setOf("key")))
        val original = bytes.copyOf()
        try {
            BackupPreferenceRules.decode(bytes, mapOf("ui" to mapOf("key" to BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.BOOLEAN))))
            fail("expected type rejection")
        } catch (e: IllegalArgumentException) { assertFalse(e.message.orEmpty().contains(secret)) }
        assertArrayEquals(original, bytes)
        try {
            BackupPreferenceRules.decode(("broken-json " + secret).toByteArray(), emptyMap())
            fail("expected malformed document rejection")
        } catch (e: IllegalArgumentException) {
            assertFalse(e.message.orEmpty().contains(secret))
            assertNull(e.cause)
        }
    }
}
