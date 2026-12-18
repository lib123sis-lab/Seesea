/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.perf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G62: memory tier decision table, per-tier tuning numbers and the user-setting clamp.
 *
 * Pure JVM test: [decide] / [tuningFor] / [clampRequested] take plain values, so no Robolectric
 * or device memory is needed.
 */
class MemoryTierTest {

    private val gib = 1024L * 1024L * 1024L

    // --- three-tier boundaries -----------------------------------------------------------------

    @Test
    fun exactlyThreeGiBIsBalanced() {
        assertEquals(MemoryTier.BALANCED, MemoryTierPolicy.decide(3 * gib, isLowRamDevice = false, lowMemory = false))
    }

    @Test
    fun justBelowThreeGiBIsLean() {
        assertEquals(MemoryTier.LEAN, MemoryTierPolicy.decide(3 * gib - 1, isLowRamDevice = false, lowMemory = false))
    }

    @Test
    fun exactlySixGiBIsFull() {
        assertEquals(MemoryTier.FULL, MemoryTierPolicy.decide(6 * gib, isLowRamDevice = false, lowMemory = false))
    }

    @Test
    fun justBelowSixGiBIsBalanced() {
        assertEquals(
            MemoryTier.BALANCED,
            MemoryTierPolicy.decide(6 * gib - 1, isLowRamDevice = false, lowMemory = false),
        )
    }

    @Test
    fun ordinaryFourGiBDeviceIsBalanced() {
        assertEquals(MemoryTier.BALANCED, MemoryTierPolicy.decide(4 * gib, isLowRamDevice = false, lowMemory = false))
    }

    @Test
    fun hugeTotalIsFull() {
        assertEquals(
            MemoryTier.FULL,
            MemoryTierPolicy.decide(Long.MAX_VALUE, isLowRamDevice = false, lowMemory = false),
        )
    }

    // --- low-RAM flag / pressure flag precedence -----------------------------------------------

    @Test
    fun lowRamDeviceForcesLeanEvenWithEightGiB() {
        assertEquals(MemoryTier.LEAN, MemoryTierPolicy.decide(8 * gib, isLowRamDevice = true, lowMemory = false))
    }

    @Test
    fun lowRamDeviceStaysLeanUnderMemoryPressure() {
        assertEquals(MemoryTier.LEAN, MemoryTierPolicy.decide(8 * gib, isLowRamDevice = true, lowMemory = true))
    }

    @Test
    fun lowMemoryLowersFullToBalanced() {
        assertEquals(MemoryTier.BALANCED, MemoryTierPolicy.decide(8 * gib, isLowRamDevice = false, lowMemory = true))
    }

    @Test
    fun lowMemoryKeepsBalanced() {
        assertEquals(MemoryTier.BALANCED, MemoryTierPolicy.decide(4 * gib, isLowRamDevice = false, lowMemory = true))
    }

    @Test
    fun lowMemoryNeverRaisesLean() {
        assertEquals(MemoryTier.LEAN, MemoryTierPolicy.decide(2 * gib, isLowRamDevice = false, lowMemory = true))
        assertEquals(MemoryTier.LEAN, MemoryTierPolicy.decide(2 * gib, isLowRamDevice = true, lowMemory = true))
    }

    // --- malformed input ------------------------------------------------------------------------

    @Test
    fun negativeTotalIsLean() {
        assertEquals(MemoryTier.LEAN, MemoryTierPolicy.decide(-1, isLowRamDevice = false, lowMemory = false))
        assertEquals(MemoryTier.LEAN, MemoryTierPolicy.decide(-1, isLowRamDevice = false, lowMemory = true))
    }

    @Test
    fun zeroTotalIsLean() {
        assertEquals(MemoryTier.LEAN, MemoryTierPolicy.decide(0, isLowRamDevice = false, lowMemory = false))
    }

    // --- tuning table ---------------------------------------------------------------------------

    @Test
    fun fullTuningValues() {
        assertEquals(Tuning(4, 30, 96, 3), MemoryTierPolicy.tuningFor(MemoryTier.FULL))
    }

    @Test
    fun balancedTuningValues() {
        assertEquals(Tuning(2, 24, 48, 2), MemoryTierPolicy.tuningFor(MemoryTier.BALANCED))
    }

    @Test
    fun leanTuningValues() {
        assertEquals(Tuning(1, 16, 0, 1), MemoryTierPolicy.tuningFor(MemoryTier.LEAN))
    }

    @Test
    fun tuningGetsStricterAsTierDrops() {
        val full = MemoryTierPolicy.tuningFor(MemoryTier.FULL)
        val balanced = MemoryTierPolicy.tuningFor(MemoryTier.BALANCED)
        val lean = MemoryTierPolicy.tuningFor(MemoryTier.LEAN)
        assertTrue(full.nineKeyPrewarmShards > balanced.nineKeyPrewarmShards)
        assertTrue(balanced.nineKeyPrewarmShards > lean.nineKeyPrewarmShards)
        assertTrue(full.candidateCap > balanced.candidateCap)
        assertTrue(balanced.candidateCap > lean.candidateCap)
        assertTrue(full.learnedBoostCap > balanced.learnedBoostCap)
        assertTrue(balanced.learnedBoostCap > lean.learnedBoostCap)
        assertTrue(full.latinCandidates > balanced.latinCandidates)
        assertTrue(balanced.latinCandidates > lean.latinCandidates)
    }

    // --- user-setting clamp ---------------------------------------------------------------------

    @Test
    fun clampKeepsRequestedValueInsideRange() {
        assertEquals(20, MemoryTierPolicy.clampRequested(20, MemoryTier.BALANCED, min = 8))
        assertEquals(8, MemoryTierPolicy.clampRequested(8, MemoryTier.LEAN, min = 8))
    }

    @Test
    fun clampCapsRequestedValueAtTierCeiling() {
        assertEquals(30, MemoryTierPolicy.clampRequested(100, MemoryTier.FULL, min = 8))
        assertEquals(24, MemoryTierPolicy.clampRequested(100, MemoryTier.BALANCED, min = 8))
        assertEquals(16, MemoryTierPolicy.clampRequested(100, MemoryTier.LEAN, min = 8))
    }

    @Test
    fun clampRaisesRequestedValueToMinimum() {
        assertEquals(8, MemoryTierPolicy.clampRequested(2, MemoryTier.FULL, min = 8))
        assertEquals(8, MemoryTierPolicy.clampRequested(Int.MIN_VALUE, MemoryTier.LEAN, min = 8))
    }

    @Test
    fun clampAtExactBoundsIsUnchanged() {
        assertEquals(8, MemoryTierPolicy.clampRequested(8, MemoryTier.LEAN, min = 8))
        assertEquals(16, MemoryTierPolicy.clampRequested(16, MemoryTier.LEAN, min = 8))
        assertEquals(30, MemoryTierPolicy.clampRequested(30, MemoryTier.FULL, min = 8))
    }

    @Test
    fun clampKeepsFloorWhenFloorIsAboveTierCap() {
        // An inverted range must not throw; the feature floor wins.
        assertEquals(20, MemoryTierPolicy.clampRequested(5, MemoryTier.LEAN, min = 20))
        assertEquals(30, MemoryTierPolicy.clampRequested(5, MemoryTier.BALANCED, min = 30))
    }

    @Test
    fun clampNeverExceedsStaticRuleCap() {
        // FULL candidateCap (30) is already inside NineKeyCandidateRules.MAX_CANDIDATES (32);
        // this guards the table itself rather than the clamp implementation.
        assertTrue(MemoryTierPolicy.tuningFor(MemoryTier.FULL).candidateCap <= 32)
    }
}
