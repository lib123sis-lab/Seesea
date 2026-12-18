/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G35: pins the shape of the long-press backspace acceleration curve.
 */
class BackspaceRepeatCurveTest {

    @Test
    fun endpointsAreExact() {
        assertEquals(260L, BackspaceRepeatCurve.intervalMs(0L))
        assertEquals(45L, BackspaceRepeatCurve.intervalMs(2000L))
    }

    @Test
    fun intervalIsMonotonicallyNonIncreasing() {
        val samples = listOf(100L, 500L, 1000L, 1500L, 2000L, 5000L)
        var previous = Long.MAX_VALUE
        for (held in samples) {
            val current = BackspaceRepeatCurve.intervalMs(held)
            assertTrue(
                "interval at ${held}ms ($current) must not exceed the previous one ($previous)",
                current <= previous
            )
            assertTrue("interval must stay within 45..260", current in 45L..260L)
            previous = current
        }
        // Before the ramp ends the curve must really accelerate, not just stay flat.
        assertTrue(BackspaceRepeatCurve.intervalMs(100L) > BackspaceRepeatCurve.intervalMs(1000L))
        assertTrue(BackspaceRepeatCurve.intervalMs(1000L) > BackspaceRepeatCurve.intervalMs(1500L))
        assertTrue(BackspaceRepeatCurve.intervalMs(1500L) > BackspaceRepeatCurve.intervalMs(2000L))
    }

    @Test
    fun staysAtFastestAfterRampUp() {
        for (held in listOf(2000L, 2001L, 3000L, 5000L, 60_000L, Long.MAX_VALUE)) {
            assertEquals("held=${held}ms must stay at the floor", 45L, BackspaceRepeatCurve.intervalMs(held))
        }
    }

    @Test
    fun negativeOrMalformedInputFallsBackToInitialInterval() {
        for (held in listOf(-1L, -1000L, Long.MIN_VALUE)) {
            assertEquals(260L, BackspaceRepeatCurve.intervalMs(held))
        }
    }

    @Test
    fun wordModeStartsAtNineHundredMilliseconds() {
        assertFalse(BackspaceRepeatCurve.countsWords(0L))
        assertFalse(BackspaceRepeatCurve.countsWords(899L))
        assertTrue(BackspaceRepeatCurve.countsWords(900L))
        assertTrue(BackspaceRepeatCurve.countsWords(2000L))
    }

    @Test
    fun deletionsAccumulateFasterAsTheCurveAccelerates() {
        assertEquals(0, BackspaceRepeatCurve.deletionsFor(0L, false))
        assertEquals(0, BackspaceRepeatCurve.deletionsFor(-100L, true))
        val atOneSecond = BackspaceRepeatCurve.deletionsFor(1000L, false)
        val atTwoSeconds = BackspaceRepeatCurve.deletionsFor(2000L, true)
        val atFiveSeconds = BackspaceRepeatCurve.deletionsFor(5000L, true)
        assertTrue(atOneSecond >= 1)
        assertTrue(atTwoSeconds > atOneSecond)
        assertTrue(atFiveSeconds > atTwoSeconds)
    }
}
