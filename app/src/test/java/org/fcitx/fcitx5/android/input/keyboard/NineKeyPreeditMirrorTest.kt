/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NineKeyPreeditMirrorTest {

    @Test
    fun pureDigitRunIsMirroredVerbatim() {
        assertEquals("5753", NineKeyPreeditMirror.remainingDigits("5753"))
        assertFalse(NineKeyPreeditMirror.hasCommittedText("5753"))
    }

    @Test
    fun digitsAfterCommittedHanziAreKept() {
        assertEquals("53", NineKeyPreeditMirror.remainingDigits("你53"))
        assertTrue(NineKeyPreeditMirror.hasCommittedText("你53"))
        assertEquals("", NineKeyPreeditMirror.remainingDigits("你好"))
    }

    @Test
    fun syllableSeparatorsAreIgnored() {
        assertEquals("97", NineKeyPreeditMirror.remainingDigits("97"))
        assertEquals("4486", NineKeyPreeditMirror.remainingDigits("战双帕4486"))
    }

    @Test
    fun tailIsCappedAtDecoderBudget() {
        val long = "5".repeat(NineKeyCandidateRules.MAX_DIGITS + 6)
        assertEquals(
            NineKeyCandidateRules.MAX_DIGITS,
            NineKeyPreeditMirror.remainingDigits(long).length
        )
    }
}
