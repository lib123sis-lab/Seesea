/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package org.fcitx.fcitx5.android.data.theme

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryPressurePolicyTest {

    private val gib = 1024L * 1024 * 1024

    @Test
    fun systemFlagWinsOverAvailableMemory() {
        assertTrue(MemoryPressurePolicy.isExtreme(true, 8 * gib, 8 * gib))
    }

    @Test
    fun availableBelowOneSixteenthOfTotalIsExtreme() {
        // 2 GiB total: the threshold is 128 MiB, so 60 MiB left counts as extreme.
        assertTrue(MemoryPressurePolicy.isExtreme(false, 60L * 1024 * 1024, 2 * gib))
    }

    @Test
    fun comfortableMemoryIsNotExtreme() {
        assertFalse(MemoryPressurePolicy.isExtreme(false, 1024L * 1024 * 1024, 2 * gib))
    }

    @Test
    fun unknownTotalOnlyTrustsTheSystemFlag() {
        assertFalse(MemoryPressurePolicy.isExtreme(false, 1L, 0L))
        assertFalse(MemoryPressurePolicy.isExtreme(false, 1L, -1L))
    }

    @Test
    fun zeroAvailableMemoryIsTreatedAsUnknown() {
        // availMem is never 0 on a real device; 0 means the reading is unusable, so only the
        // system flag is trusted (see MemoryPressurePolicy.isExtreme).
        assertFalse(MemoryPressurePolicy.isExtreme(false, 0L, 2 * gib))
    }
}
