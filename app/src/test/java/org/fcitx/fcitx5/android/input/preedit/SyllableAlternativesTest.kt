/*
 * Copyright (C) 2026 Fcitx5 for Android Contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */

package org.fcitx.fcitx5.android.input.preedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** D-07: the expanded-window left column is fed by this pure list builder. */
class SyllableAlternativesTest {

    private val readings = setOf(
        "ni", "niang", "niao", "nian", "nin", "ning",
        "hao", "zhong", "guo", "wo", "shi", "de",
    )

    @Test
    fun keepsTheOriginalReadingFirstAndThenItsPeers() {
        val items = SyllableAlternatives.forReading("ni", readings)
        assertEquals("ni", items.first())
        assertTrue(items.size in 2..SyllableAlternatives.LIMIT)
        assertTrue(items.drop(1).all { it.startsWith("n") })
        assertTrue(items.drop(1).all { kotlin.math.abs(it.length - "ni".length) <= 1 })
    }

    @Test
    fun longestCommonPrefixWinsAmongPeers() {
        // nian / nin / niao / niang all keep the two-letter prefix; "nian"-like peers come before
        // the ones that only share the first letter.
        val items = SyllableAlternatives.forReading("niang", readings)
        val peers = items.drop(1)
        val firstMismatch = peers.firstOrNull { !it.startsWith("nia") }
        if (firstMismatch != null) {
            assertTrue(items.indexOf(firstMismatch) > 1)
        }
    }

    @Test
    fun rejectsReadingsThatAreNotInTheTable() {
        assertTrue(SyllableAlternatives.forReading("zzz", readings).isEmpty())
        assertTrue(SyllableAlternatives.forReading("", readings).isEmpty())
    }

    @Test
    fun normalisesCaseBeforeLookingUpTheReading() {
        assertEquals("ni", SyllableAlternatives.forReading("NI", readings).first())
    }
}
