/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * U4: the first candidate keeps its content width (capped at 60% of the strip), the rest split the
 * remaining width evenly.
 */
class FirstCandidateWidthTest {

    private fun firstWidth(contentWidth: Int, screenWidth: Int) =
        FirstCandidateWidth.firstWidth(contentWidth, screenWidth)

    private fun restWidth(screenWidth: Int, firstWidth: Int, restCount: Int) =
        FirstCandidateWidth.restWidth(screenWidth, firstWidth, restCount)

    @Test
    fun shortFirstCandidateKeepsItsOwnWidthAndDoesNotFillTheStrip() {
        // 80px of text in a 1000px strip: no reason to stretch it to an equal 166px slot.
        assertEquals(80, firstWidth(80, 1000))
        assertTrue(firstWidth(80, 1000) < 1000)
    }

    @Test
    fun longFirstCandidateIsNotEllipsizedButCappedAtSixtyPercent() {
        assertEquals(600, firstWidth(900, 1000))
        assertEquals(600, firstWidth(600, 1000))
        assertEquals(60, firstWidth(500, 100))
    }

    @Test
    fun remainingCandidatesSplitTheRestEvenly() {
        // first takes 300px of 1000px, two chips follow: (1000 - 300) / 2.
        assertEquals(350, restWidth(1000, 300, 2))
        // long first: 400px left over four chips.
        assertEquals(100, restWidth(1000, 600, 4))
        assertEquals(0, restWidth(1000, 300, 0))
    }

    @Test
    fun atLeastOneCandidateNeverProducesAnEmptyStrip() {
        val first = firstWidth(900, 1000)
        assertTrue(first > 0)
        // One remaining chip gets everything that is left, not an empty cell.
        assertEquals(400, restWidth(1000, first, 1))
        assertTrue(restWidth(1000, first, 1) > 0)
    }

    @Test
    fun invalidWidthsAreClampedInsteadOfGoingNegative() {
        assertEquals(0, firstWidth(0, 1000))
        assertEquals(400, firstWidth(400, 0))
        assertEquals(0, restWidth(1000, 1200, 3))
    }
}
