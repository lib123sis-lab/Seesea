/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.bar

import org.fcitx.fcitx5.android.data.contacts.ContactCandidateIndex
import org.fcitx.fcitx5.android.data.prefs.CandidateChipDensity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 三.1: the typed-chip model is pure (no Android deps), so the strip's grouping, prefix and
 * density rules are pinned here instead of only in the emulator.
 */
class CandidateChipTypesTest {

    @Test
    fun everyTypeHasItsOwnSeparatorGroup() {
        assertEquals(-1, CandidateChipType.NORMAL.group)
        assertEquals(3, CandidateChipType.ENGLISH.group)
        assertEquals(4, CandidateChipType.EMOJI.group)
        assertEquals(5, CandidateChipType.ABBREV.group)
        assertEquals(6, CandidateChipType.SPELL.group)
        assertEquals(7, CandidateChipType.FORMAT.group)
        assertEquals(8, CandidateChipType.CONTACT.group)
        // G50：纠错 chip 单独一组，且自带 `→` 前缀，decorate 不能再加符号。
        assertEquals(11, CandidateChipType.CORRECTION.group)
        assertEquals("", CandidateChipType.CORRECTION.prefix)
        // Types that draw their own separator group must not collide with each other.
        val groups = CandidateChipType.values()
            .filter { it.group >= 0 }
            .map { it.group }
        assertEquals(groups.size, groups.distinct().size)
    }

    @Test
    fun typedChipsAreDecoratedButPlainOnesAreNot() {
        assertEquals("中国电信", CandidateChipTypes.decorate("中国电信", CandidateChipType.NORMAL))
        assertEquals("简中国电信", CandidateChipTypes.decorate("中国电信", CandidateChipType.ABBREV))
        assertEquals("✎好", CandidateChipTypes.decorate("好", CandidateChipType.SPELL))
        assertEquals("ƒ2026-11-25", CandidateChipTypes.decorate("2026-11-25", CandidateChipType.FORMAT))
        assertEquals("👤张三", CandidateChipTypes.decorate("张三", CandidateChipType.CONTACT))
        // Emoji/English chips are recognizable by their own text.
        assertEquals("😀", CandidateChipTypes.decorate("😀", CandidateChipType.EMOJI))
        assertEquals("hello", CandidateChipTypes.decorate("hello", CandidateChipType.ENGLISH))
    }

    @Test
    fun densityReadsThePersistedPreferenceAndToggles() {
        assertEquals(CandidateChipDensity.COMFORTABLE, CandidateChipDensity.fromRaw(null))
        assertEquals(CandidateChipDensity.COMFORTABLE, CandidateChipDensity.fromRaw("comfortable"))
        assertEquals(CandidateChipDensity.COMPACT, CandidateChipDensity.fromRaw("compact"))
        assertEquals(CandidateChipDensity.COMFORTABLE, CandidateChipDensity.fromRaw("garbage"))
        assertEquals(CandidateChipDensity.COMPACT, CandidateChipDensity.toggled(CandidateChipDensity.COMFORTABLE))
        assertEquals(CandidateChipDensity.COMFORTABLE, CandidateChipDensity.toggled(CandidateChipDensity.COMPACT))
        // Round-tripping the persisted value must not drift the enum's stored string.
        CandidateChipDensity.values().forEach {
            assertEquals(it, CandidateChipDensity.fromRaw(it.prefValue))
        }
        assertEquals("candidate_enhancements", CandidateChipDensity.PREF_FILE)
        assertEquals("chip_density", CandidateChipDensity.PREF_KEY)
    }

    @Test
    fun contactIndexInstallsAndClearsNames() {
        ContactCandidateIndex.clear()
        assertTrue(ContactCandidateIndex.isEmpty())
        assertFalse(ContactCandidateIndex.contains("张三"))

        ContactCandidateIndex.install(listOf("张三", "  ", "李四"))
        assertFalse(ContactCandidateIndex.isEmpty())
        assertTrue(ContactCandidateIndex.contains("张三"))
        assertTrue(ContactCandidateIndex.contains("李四"))
        assertFalse(ContactCandidateIndex.contains("王五"))
        // Blank entries are not installed.
        assertFalse(ContactCandidateIndex.contains("  "))

        ContactCandidateIndex.install(listOf("王五"))
        assertFalse(ContactCandidateIndex.contains("张三"))
        assertTrue(ContactCandidateIndex.contains("王五"))

        ContactCandidateIndex.clear()
        assertTrue(ContactCandidateIndex.isEmpty())
    }
}
