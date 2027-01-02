// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Test

class AdaptiveCorrectionWeightsTest {
    @Test fun onlyLongRapidRunsWaitForAQuietGap() {
        assertEquals(0L, AdaptiveCorrection.quietPeriod(11, 65))
        assertEquals(0L, AdaptiveCorrection.quietPeriod(18, 0))
        assertEquals(0L, AdaptiveCorrection.quietPeriod(18, 167))
        assertEquals(84L, AdaptiveCorrection.quietPeriod(18, 30))
        assertEquals(87L, AdaptiveCorrection.quietPeriod(18, 67))
        assertEquals(116L, AdaptiveCorrection.quietPeriod(18, 100))
    }

    @Test fun aRepeatedPairReadsOnlyOnceWhileKeepingTheTouchAtEachPosition() {
        var reads = 0
        val weights = AdaptiveCorrection.queryWeights("nn", { position, _ -> position }) { pair ->
            reads++
            assertEquals("nm", pair)
            4
        }
        assertEquals(0, reads)
        assertEquals(9, weights(0, 'm'))
        assertEquals(10, weights(1, 'm'))
        assertEquals(1, reads)
        val next = AdaptiveCorrection.queryWeights("66", { _, _ -> 0 }) { 2 }
        assertEquals(3, next(1, '7'))
    }

    @Test fun privateInputNeverLooksUpLearnedWeights() {
        val weights = AdaptiveCorrection.queryWeights("abc", null) { error("Private input") }
        assertEquals(0, weights(1, 'n'))
    }

    @Test fun onlyPendingLongSpellingsStartAShadowLookupEarlier() {
        assertEquals(16L, AdaptiveCorrection.delayMillis(12, false, pending = true))
        assertEquals(24L, AdaptiveCorrection.delayMillis(8, false, pending = true))
        assertEquals(45L, AdaptiveCorrection.delayMillis(7, false, pending = true))
        assertEquals(32L, AdaptiveCorrection.delayMillis(12, true, pending = true))
    }

    @Test fun delayKeepsTheExistingLayoutThresholds() {
        assertEquals(80L, AdaptiveCorrection.delayMillis(5, false))
        assertEquals(45L, AdaptiveCorrection.delayMillis(6, false))
        assertEquals(24L, AdaptiveCorrection.delayMillis(12, false))
        assertEquals(60L, AdaptiveCorrection.delayMillis(11, true))
        assertEquals(32L, AdaptiveCorrection.delayMillis(12, true))
    }
}
