// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.keycustom

import org.junit.Assert.*
import org.junit.Test

class TapSequenceTest {
    private val text = KeyBinding.Text("x")
    private val single = KeyGesture.TAP
    private val double = KeyGesture.DOUBLE
    private val triple = KeyGesture.taps(3)

    @Test fun repeatedKeysWithoutAssignedSequencesDoNotWait() {
        val taps = TapSequence(mapOf(KeyGesture.HOLD to text, double to KeyBinding.Off))
        assertFalse(taps.enabled)
        repeat(3) { assertEquals(listOf(single), taps.tap()) }
        assertFalse(taps.pending)
    }

    @Test fun higherCountHoldsBothNativeAndCustomDouble() {
        for (bindings in listOf(mapOf(triple to text), mapOf(triple to text, double to text))) {
            val taps = TapSequence(bindings, nativeDouble = true)
            repeat(2) { assertTrue(taps.tap().isEmpty()) }
            assertEquals(listOf(triple), taps.tap())
            assertTrue(taps.flush().isEmpty())
            repeat(2) { assertTrue(taps.tap().isEmpty()) }
            assertEquals(listOf(double), taps.flush())
        }
    }

    @Test fun noLostLettersOrStaleTapsAfterCancel() {
        val taps = TapSequence(mapOf(triple to text, KeyGesture.taps(21) to text))
        repeat(2) { taps.tap() }
        assertEquals(listOf(single, single), taps.flush())
        repeat(7) { taps.tap() }
        assertEquals(listOf(triple, triple, single), taps.flush())
        repeat(20) { taps.tap() }
        taps.reset()
        assertTrue(taps.flush().isEmpty())
        repeat(20) { assertTrue(taps.tap().isEmpty()) }
        assertEquals(listOf(KeyGesture.taps(21)), taps.tap())
    }
}
