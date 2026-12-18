/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Test

class CandidateStripCapacityTest {

    @Test
    fun noCandidatesMeansNoCapacity() {
        assertEquals(0, CandidateStripCapacity.capacity(1080, 180, 0))
    }

    @Test
    fun unmeasuredStripAssumesUpperBound() {
        // Before the first layout pass the strip has no width; the component must still be able
        // to publish, so capacity falls back to `max`.
        assertEquals(12, CandidateStripCapacity.capacity(0, 180, 12))
        assertEquals(12, CandidateStripCapacity.capacity(-1, 180, 12))
    }

    @Test
    fun capacityDividesMeasuredWidth() {
        // 1080px / 180px = 6 chips.
        assertEquals(6, CandidateStripCapacity.capacity(1080, 180, 12))
    }

    @Test
    fun capacityClampsToAtLeastOneChip() {
        assertEquals(1, CandidateStripCapacity.capacity(100, 180, 12))
    }

    @Test
    fun trailingReserveShrinksCapacity() {
        // Item 113: 1080 - 180 reserve leaves room for 5 chips instead of 6.
        assertEquals(5, CandidateStripCapacity.capacity(1080, 180, 12, reservedWidthPx = 180))
    }

    @Test
    fun oversizedReserveStillLeavesOneChip() {
        assertEquals(
            1,
            CandidateStripCapacity.capacity(1080, 180, 12, reservedWidthPx = 10_000)
        )
    }
}
