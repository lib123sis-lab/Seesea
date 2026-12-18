/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NumberPageDigitsTest {

    @Test
    fun asciiDigitsMapToThemselves() {
        assertEquals('1', NumberPageDigits.digitForSym(0x31))
        assertEquals('0', NumberPageDigits.digitForSym(0x30))
    }

    @Test
    fun numpadDigitsMapToTheirCharacters() {
        assertEquals('1', NumberPageDigits.digitForSym(0xffb1))
        assertEquals('9', NumberPageDigits.digitForSym(0xffb9))
        assertEquals('0', NumberPageDigits.digitForSym(0xffb0))
    }

    @Test
    fun otherSymbolsHaveNoDigit() {
        assertNull(NumberPageDigits.digitForSym(0x2e))
        assertNull(NumberPageDigits.digitForSym(0xffab))
    }
}
