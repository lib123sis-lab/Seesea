/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.CandidateStripCapacity
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * G79: the strip's "1/N" denominator must be `ceil(total / capacity)` of the strip itself, not
 * the expanded grid's page count. These cases pin the arithmetic the bar and the dropdown share.
 */
class CandidateStripPagingTest {

    @Test
    fun twoChipsThatFitOnePageReportOnePage() {
        // The reported bug: `zheshenkuaile` holds two local chips and the strip fits both.
        // The old label showed 1/18 because it borrowed the dropdown's page count.
        assertEquals(1, CandidateStripPaging.pageCount(total = 2, capacity = 2))
        assertEquals(1, CandidateStripPaging.pageCount(total = 2, capacity = 6))
        assertEquals(1, CandidateStripPaging.pageCount(total = 1, capacity = 1))
    }

    @Test
    fun pagesRoundUpAndCoverEveryChip() {
        assertEquals(2, CandidateStripPaging.pageCount(total = 7, capacity = 4))
        assertEquals(3, CandidateStripPaging.pageCount(total = 9, capacity = 4))
        assertEquals(2, CandidateStripPaging.pageCount(total = 8, capacity = 4))
        assertEquals(4, CandidateStripPaging.pageCount(total = 8, capacity = 2))
    }

    @Test
    fun noCandidatesOrNoCapacityMeansOnePage() {
        // No label should ever be derived from a zero denominator ("1/0") or an empty list.
        assertEquals(1, CandidateStripPaging.pageCount(total = 0, capacity = 4))
        assertEquals(1, CandidateStripPaging.pageCount(total = -1, capacity = 4))
        assertEquals(1, CandidateStripPaging.pageCount(total = 5, capacity = 0))
        assertEquals(1, CandidateStripPaging.pageCount(total = 5, capacity = -3))
    }

    @Test
    fun capacityAndPagingAgreeForAMeasuredStrip() {
        // A 1080px strip with 180px chips holds 6 chips; 13 candidates then need three pages.
        val capacity = CandidateStripCapacity.capacity(1080, 180, max = 13)
        assertEquals(6, capacity)
        assertEquals(3, CandidateStripPaging.pageCount(total = 13, capacity = capacity))
    }
}
