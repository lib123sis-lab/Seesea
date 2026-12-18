/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class NineKeyTimingTest {

    @Test
    fun backspaceRepeatTiming() {
        assertEquals(400L, NineKeyBackspaceTiming.INITIAL_DELAY_MS)
        assertEquals(60L, NineKeyBackspaceTiming.INTERVAL_MS)
    }

    @Test
    fun commitUndoWindowExpiresAfterThreeSeconds() {
        val undo = CommitUndoWindow()
        undo.record("你好", "64", 10_000L)
        assertEquals("64", undo.digitsForUndo())
        assertEquals("你好", undo.take(12_999L))
        assertNull(undo.take(13_000L))
        assertFalse(undo.isArmed)

        undo.record("你好", "64", 20_000L)
        assertNull(undo.take(23_001L))
        undo.clear()
        assertFalse(undo.isArmed)
    }

    @Test
    fun commitUndoRestoresDigits() {
        val undo = CommitUndoWindow()
        undo.record("谢谢", "94", 30_000L)
        assertEquals("谢谢" to "94", undo.takeUndo(31_000L))
        assertNull(undo.takeUndo(31_001L))
    }
}
