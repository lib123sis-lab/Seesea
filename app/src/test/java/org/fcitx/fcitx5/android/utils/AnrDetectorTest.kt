// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class AnrDetectorTest {

    @Test
    fun stallIsReportedOnce() {
        val stalls = mutableListOf<Long>()
        val detector = AnrDetector(thresholdMs = 5_000) { stalls += it }
        detector.beat(0)
        detector.beat(100)
        detector.beat(6_000)
        detector.beat(6_100)
        assertEquals(listOf(5_900L), stalls)
    }

    @Test
    fun regularBeatsNeverReport() {
        val stalls = mutableListOf<Long>()
        val detector = AnrDetector(thresholdMs = 1_000) { stalls += it }
        repeat(100) { detector.beat(it * 16L) }
        assertEquals(emptyList<Long>(), stalls)
    }

    @Test
    fun resetClearsHistory() {
        val stalls = mutableListOf<Long>()
        val detector = AnrDetector(thresholdMs = 1_000) { stalls += it }
        detector.beat(0)
        detector.beat(4_000)
        detector.reset()
        detector.beat(10_000)
        assertEquals(1, stalls.size)
    }
}