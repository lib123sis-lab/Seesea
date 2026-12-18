// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.backup

import org.fcitx.fcitx5.android.data.backup.BackupPreferenceValues
import org.junit.Assert.*
import org.junit.Test

class BackupPreferenceValuesTest {
    private fun rejects(block: () -> Unit) {
        try { block(); fail("expected rejection") } catch (_: IllegalArgumentException) { }
    }
    @Test fun knownKeysKeepAllSupportedPreferenceTypes() {
        val values: Map<String, Any> = linkedMapOf("text" to "刘看山", "boolean" to true, "integer" to 42,
            "long" to 3000000000L, "float" to 1.25f, "set" to setOf("z", "a"))
        val allowed = mapOf("ui" to values.keys)
        val bytes = BackupPreferenceValues.encode(mapOf("ui" to values), allowed)
        assertEquals(mapOf("ui" to values), BackupPreferenceValues.decode(bytes, allowed))
    }
    @Test fun unknownKeysAndStoresAreNeverExported() {
        val stores = mapOf("ui" to mapOf("order" to "translation", "api-token" to "fake-test-secret"),
            "clipboard-sync" to mapOf("trust" to "fake-test-pairing"))
        val allowed = mapOf("ui" to setOf("order"))
        val bytes = BackupPreferenceValues.encode(stores, allowed)
        assertFalse(bytes.toString(Charsets.UTF_8).contains("fake-test"))
        assertEquals(mapOf("ui" to mapOf("order" to "translation")), BackupPreferenceValues.decode(bytes, allowed))
    }
    @Test fun outputIsDeterministicAndDoesNotMutateSets() {
        val values = linkedSetOf("z", "a")
        val a = BackupPreferenceValues.encode(mapOf("ui" to linkedMapOf("b" to values, "a" to 1)), mapOf("ui" to setOf("a", "b")))
        val b = BackupPreferenceValues.encode(mapOf("ui" to linkedMapOf("a" to 1, "b" to setOf("a", "z"))), mapOf("ui" to setOf("b", "a")))
        assertArrayEquals(a, b)
        assertEquals(listOf("z", "a"), values.toList())
    }
    @Test fun nonFiniteUnknownTypesAndMixedSetsAreRejected() {
        val allowed = mapOf("ui" to setOf("x"))
        for (value in listOf(Float.NaN, Float.POSITIVE_INFINITY, 1.2, setOf("a", 1), Any()))
            rejects { BackupPreferenceValues.encode(mapOf("ui" to mapOf("x" to value)), allowed) }
    }
    @Test fun retiredEntriesAreSkippedOnlyWhenTheCallerOptsIn() {
        val allowed = mapOf("ui" to setOf("order"))
        val legacy = """{"schemaVersion":1,"entries":[{"store":"ui","key":"order","type":"string","value":"translation"},{"store":"ui","key":"online-consent","type":"boolean","value":"true"}]}"""
        rejects { BackupPreferenceValues.decode(legacy.toByteArray(), allowed) }
        assertEquals(mapOf("ui" to mapOf("order" to "translation")),
            BackupPreferenceValues.decode(legacy.toByteArray(), allowed, skipUnknown = true))
    }
    @Test fun schemaUnknownKeysAndInvalidTypeCannotBeRestored() {
        val allowed = mapOf("ui" to setOf("x"))
        val bytes = BackupPreferenceValues.encode(mapOf("ui" to mapOf("x" to true)), allowed)
        rejects { BackupPreferenceValues.decode(bytes, emptyMap()) }
        rejects { BackupPreferenceValues.decode(bytes.toString(Charsets.UTF_8).replace("\"schemaVersion\":1", "\"schemaVersion\":9").toByteArray(), allowed) }
        rejects { BackupPreferenceValues.decode(bytes.toString(Charsets.UTF_8).replace("boolean", "invented").toByteArray(), allowed) }
    }
    @Test fun malformedUtf8OversizeAndRepeatedKeysAreRejected() {
        val allowed = mapOf("ui" to setOf("x"))
        rejects { BackupPreferenceValues.decode(byteArrayOf(0xc3.toByte(), 0x28), allowed) }
        rejects { BackupPreferenceValues.decode(ByteArray(2 * 1024 * 1024 + 1), allowed) }
        val repeated = """{"schemaVersion":1,"entries":[{"store":"ui","key":"x","type":"boolean","value":"true"},{"store":"ui","key":"x","type":"boolean","value":"false"}]}"""
        rejects { BackupPreferenceValues.decode(repeated.toByteArray(), allowed) }
    }
}
