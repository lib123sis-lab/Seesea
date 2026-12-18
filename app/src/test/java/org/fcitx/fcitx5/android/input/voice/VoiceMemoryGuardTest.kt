/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */

package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceMemoryGuardTest {

    private val mb = 1024L * 1024L

    @Test
    fun fullModelWhenMemoryIsComfortable() {
        val decision = VoiceMemoryGuard.decide(
            lowRamDevice = false,
            availableBytes = 2_048L * mb,
            maxHeapBytes = 512L * mb,
            highPrecisionInstalled = true,
        )
        assertFalse(decision.useCompactModel)
        assertTrue(decision.preloadPunctuation)
        assertEquals("full", decision.reason)
    }

    @Test
    fun compactModelWhenAvailableMemoryIsTight() {
        val decision = VoiceMemoryGuard.decide(
            lowRamDevice = false,
            availableBytes = 512L * mb,
            maxHeapBytes = 512L * mb,
            highPrecisionInstalled = true,
        )
        assertTrue(decision.useCompactModel)
        assertFalse(decision.preloadPunctuation)
        assertEquals("compact-model-no-punctuation", decision.reason)
    }

    @Test
    fun compactModelOnLowRamDevicesEvenWithMemory() {
        val decision = VoiceMemoryGuard.decide(
            lowRamDevice = true,
            availableBytes = 3_072L * mb,
            maxHeapBytes = 512L * mb,
            highPrecisionInstalled = true,
        )
        assertTrue(decision.useCompactModel)
        assertFalse(decision.preloadPunctuation)
    }

    @Test
    fun compactModelWhenHeapIsSmallEvenWithFreeRam() {
        val decision = VoiceMemoryGuard.decide(
            lowRamDevice = false,
            availableBytes = 3_072L * mb,
            maxHeapBytes = 192L * mb,
            highPrecisionInstalled = true,
        )
        assertTrue(decision.useCompactModel)
        assertFalse(decision.preloadPunctuation)
    }

    @Test
    fun punctuationStillSkippedWithoutFreeRamEvenWithBaseModel() {
        val decision = VoiceMemoryGuard.decide(
            lowRamDevice = false,
            availableBytes = 1_000L * mb,
            maxHeapBytes = 512L * mb,
            highPrecisionInstalled = false,
        )
        assertFalse(decision.useCompactModel)
        assertFalse(decision.preloadPunctuation)
        assertEquals("full-model-no-punctuation", decision.reason)
    }

    @Test
    fun unknownMemoryIsTreatedAsTight() {
        val decision = VoiceMemoryGuard.decide(
            lowRamDevice = false,
            availableBytes = 0L,
            maxHeapBytes = 512L * mb,
            highPrecisionInstalled = true,
        )
        assertTrue(decision.useCompactModel)
        assertFalse(decision.preloadPunctuation)
    }
}
