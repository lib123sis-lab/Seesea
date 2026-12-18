/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.utils

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ErrorBudgetTest {

    @After
    fun tearDown() {
        ErrorBudget.reset()
    }

    @Test
    fun emptyBudgetIsNotExceeded() {
        assertEquals(0.0, ErrorBudget.failureRate("voice"), 0.0)
        assertFalse(ErrorBudget.exceeded("voice"))
    }

    @Test
    fun singleFailureBelowMinimumSamplesIsNotExceeded() {
        repeat(19) { ErrorBudget.record("voice", true) }
        ErrorBudget.record("voice", false)
        assertEquals(20, ErrorBudget.samples("voice"))
        assertEquals(0.05, ErrorBudget.failureRate("voice"), 0.001)
        assertFalse(ErrorBudget.exceeded("voice"))
    }

    @Test
    fun failureRateAboveBudgetTripsOnceSamplesAreEnough() {
        repeat(16) { ErrorBudget.record("translation", true) }
        repeat(4) { ErrorBudget.record("translation", false) }
        assertEquals(0.2, ErrorBudget.failureRate("translation"), 0.001)
        assertFalse("exactly at budget is still allowed", ErrorBudget.exceeded("translation"))
        ErrorBudget.record("translation", false)
        assertTrue(ErrorBudget.exceeded("translation"))
    }

    @Test
    fun windowKeepsOnlyRecentResults() {
        repeat(64) { ErrorBudget.record("voice", false) }
        assertEquals(1.0, ErrorBudget.failureRate("voice"), 0.001)
        repeat(64) { ErrorBudget.record("voice", true) }
        assertEquals(0.0, ErrorBudget.failureRate("voice"), 0.001)
        assertFalse(ErrorBudget.exceeded("voice"))
    }

    @Test
    fun summaryReportsEachKey() {
        ErrorBudget.record("voice", true)
        ErrorBudget.record("voice", false)
        ErrorBudget.record("translation", true)
        val summary = ErrorBudget.summary()
        assertEquals(0.5, summary.getValue("voice"), 0.001)
        assertEquals(0.0, summary.getValue("translation"), 0.001)
    }
}
