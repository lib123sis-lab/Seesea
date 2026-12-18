/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.correction

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UserFrequencyDecayTest {
    private val day = 24L * 60L * 60L * 1000L

    @Test
    fun unchangedOnSameDay() {
        assertEquals(1.0, UserFrequencyDecay.effective(1.0, 1000L, 1000L), 1e-9)
    }

    @Test
    fun halvesAfterOneHalfLife() {
        assertEquals(0.5, UserFrequencyDecay.effective(1.0, 0L, 30 * day), 1e-9)
        assertEquals(0.25, UserFrequencyDecay.effective(1.0, 0L, 60 * day), 1e-9)
    }

    @Test
    fun futureTimestampDoesNotGrow() {
        assertEquals(1.0, UserFrequencyDecay.effective(1.0, 10 * day, 0L), 1e-9)
    }

    @Test
    fun invalidInputsBecomeZero() {
        assertEquals(0.0, UserFrequencyDecay.effective(-1.0, 0L, 0L), 1e-9)
        assertEquals(0.0, UserFrequencyDecay.effective(Double.NaN, 0L, 0L), 1e-9)
        assertEquals(0.0, UserFrequencyDecay.effective(1.0, 0L, 0L, halfLifeDays = 0.0), 1e-9)
    }

    @Test
    fun pruneDropsStaleAndCapsSize() {
        val entries = listOf(
            UserFrequencyDecay.Entry("fresh", 2.0, 0L),
            UserFrequencyDecay.Entry("stale", 0.1, 0L),
            UserFrequencyDecay.Entry("mid", 1.0, 0L)
        )
        val pruned = UserFrequencyDecay.prune(entries, 30 * day, floor = 0.2, limit = 2)
        assertEquals(listOf("fresh", "mid"), pruned.map { it.word })
    }

    @Test
    fun pruneZeroLimitIsEmpty() {
        val entries = listOf(UserFrequencyDecay.Entry("x", 1.0, 0L))
        assertTrue(UserFrequencyDecay.prune(entries, 0L, limit = 0).isEmpty())
    }
}
