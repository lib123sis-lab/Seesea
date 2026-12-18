// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinyinRecoveryTest {
    private val ic = Any()
    private fun ticket() = PinyinRecovery("你好", "nihao", 1, "甲你好乙", ic, 7, 8, 100, 1000)

    @Test fun requiresExactlyTheNextTapWithinTheWindow() {
        val offer = ticket()
        assertFalse(offer.owns(ic, 7, 8, 103, 1001))
        offer.gesture(101)
        assertFalse(offer.owns(ic, 7, 8, 102, 1002))
        offer.gesture(102)
        assertTrue(offer.owns(ic, 7, 8, 103, 1900))
        assertFalse(offer.owns(ic, 7, 8, 103, 1901))
        assertFalse(offer.owns(ic, 7, 8, 103, 999))
        assertFalse(offer.owns(ic, 7, 8, 104, 1100))
        assertFalse(offer.owns(Any(), 7, 8, 103, 1100))
        assertFalse(offer.owns(ic, 9, 8, 103, 1100))
        assertFalse(offer.owns(ic, 7, 9, 103, 1100))
    }

    @Test fun rejectsChangedEditorAndUnacknowledgedSelection() {
        val offer = ticket()
        assertTrue(offer.matches("甲你好乙", 3, 3, false))
        assertTrue(offer.matches("甲你好乙", 1, 3, true))
        assertFalse(offer.matches("甲你好乙", 3, 3, true))
        assertFalse(offer.matches("甲你好乙", 1, 3, false))
        assertFalse(offer.matches("甲你好丙", 1, 3, true))
        assertFalse(offer.matches("丙你好乙", 1, 3, true))
        assertFalse(offer.matches(null, 1, 3, true))
        assertFalse(offer.matches("甲你们乙", 1, 3, true))
    }

    @Test fun rejectsSingleCharacterNineKeyAndMixedPayloads() {
        assertTrue(PinyinRecovery.eligible("你好", "nihao"))
        assertFalse(PinyinRecovery.eligible("你", "ni"))
        assertFalse(PinyinRecovery.eligible("你好", "64426"))
        assertFalse(PinyinRecovery.eligible("你好", "ni'hao"))
        assertFalse(PinyinRecovery.eligible("你好！", "nihao"))
        assertFalse(PinyinRecovery.eligible("hello", "hello"))
    }
}
