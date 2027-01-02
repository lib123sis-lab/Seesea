/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.bar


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
        assertEquals("中国电信", CandidateChipTypes.decorate("中国电信", CandidateChipType.ABBREV))
        assertEquals("好", CandidateChipTypes.decorate("好", CandidateChipType.SPELL))
        assertEquals("ƒ2026-11-25", CandidateChipTypes.decorate("2026-11-25", CandidateChipType.FORMAT))
        // Emoji/English chips are recognizable by their own text.
        assertEquals("😀", CandidateChipTypes.decorate("😀", CandidateChipType.EMOJI))
        assertEquals("hello", CandidateChipTypes.decorate("hello", CandidateChipType.ENGLISH))
    }

}
