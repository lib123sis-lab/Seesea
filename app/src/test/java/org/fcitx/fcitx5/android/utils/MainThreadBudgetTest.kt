/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.utils

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainThreadBudgetTest {

    @After
    fun tearDown() {
        MainThreadBudget.reset()
    }

    @Test
    fun thresholdMatchesOneFrameAt60Hz() {
        assertEquals(16L, MainThreadBudget.THRESHOLD_MS)
        assertFalse(MainThreadBudget.isOverBudget(15))
        assertFalse(MainThreadBudget.isOverBudget(16))
        assertTrue(MainThreadBudget.isOverBudget(17))
    }

    @Test
    fun recordsCallsAndOverBudgetCounts() {
        MainThreadBudget.record("onStartInput", 4_000_000L)
        MainThreadBudget.record("onStartInput", 25_000_000L)
        val counter = MainThreadBudget.snapshot().getValue("onStartInput")
        assertEquals(2L, counter[0])
        assertEquals(1L, counter[1])
        assertEquals(25L, counter[2])
    }

    @Test
    fun worstDurationNeverRegresses() {
        MainThreadBudget.record("candidateUpdate", 40_000_000L)
        MainThreadBudget.record("candidateUpdate", 5_000_000L)
        assertEquals(40L, MainThreadBudget.snapshot().getValue("candidateUpdate")[2])
    }
}
