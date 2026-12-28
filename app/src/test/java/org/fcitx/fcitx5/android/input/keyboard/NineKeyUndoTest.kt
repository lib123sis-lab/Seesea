// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NineKeyUndoTest {
    @Test fun theWindowStartsAtDeletionNotDeviceBoot() {
        val undo = NineKeyUndo()
        for (delta in listOf(-1L, 0L, 3999L, 4000L, 4001L)) {
            undo.remember("6", 91_000L)
            assertEquals(if (delta in 0L..4000L) "6" else null, undo.take(91_000L + delta))
            assertNull(undo.take(91_000L + delta))
        }
    }

    @Test fun repeatAdvancesAfterASingleRestoreAndFreshInputRearms() {
        val undo = NineKeyUndo()
        undo.rememberDeletion("6", 100_000)
        assertEquals("6", undo.take(100_060))
        undo.rememberDeletion("6", 100_120)
        assertNull(undo.take(100_180))
        undo.clear()
        undo.rememberDeletion("6", 100_240)
        assertEquals("6", undo.take(100_300))
        undo.clear()
        assertNull(undo.take(100_360))
    }
}
