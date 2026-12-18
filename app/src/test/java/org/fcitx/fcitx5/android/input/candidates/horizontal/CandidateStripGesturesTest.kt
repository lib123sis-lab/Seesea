/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.junit.Assert.assertEquals
import org.junit.Test

class CandidateStripGesturesTest {

    private val density = 2.75f

    @Test
    fun fastReturnToOriginDoesNotPage() {
        assertEquals(0, CandidateStripGestures.pageDelta(4f, 1f, 3, 1400f, density))
    }

    @Test
    fun shortSlowSwipeDoesNotPage() {
        val threshold = CandidateStripGestures.MIN_DISTANCE_DP * density
        assertEquals(0, CandidateStripGestures.pageDelta(threshold - 1, 2f, 200, 100f, density))
    }

    @Test
    fun longLeftSwipeGoesNext() {
        val threshold = CandidateStripGestures.MIN_DISTANCE_DP * density
        assertEquals(1, CandidateStripGestures.pageDelta(-(threshold + 1), 2f, 200, 500f, density))
    }

    @Test
    fun longRightSwipeGoesPrevious() {
        val threshold = CandidateStripGestures.MIN_DISTANCE_DP * density
        assertEquals(-1, CandidateStripGestures.pageDelta(threshold + 1, 2f, 200, 500f, density))
    }

    @Test
    fun fastShortSwipeStillPages() {
        val threshold = CandidateStripGestures.MIN_DISTANCE_DP * density
        assertEquals(1, CandidateStripGestures.pageDelta(-(threshold / 2), 1f, 80, 900f, density))
    }

    @Test
    fun verticalOrSlowSwipeIsIgnored() {
        val threshold = CandidateStripGestures.MIN_DISTANCE_DP * density
        assertEquals(0, CandidateStripGestures.pageDelta(2f, threshold + 1, 100, 900f, density))
        assertEquals(0, CandidateStripGestures.pageDelta(threshold + 1, 2f, 900, 900f, density))
    }

    @Test
    fun predictionLimitIsFive() {
        assertEquals(0, CandidateStripGestures.predictionLimit(0))
        assertEquals(5, CandidateStripGestures.predictionLimit(9))
    }
}
