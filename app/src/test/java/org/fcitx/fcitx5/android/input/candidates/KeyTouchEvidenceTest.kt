// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class KeyTouchEvidenceTest {
    @Test fun cadenceOnlyBoostsAnUncertainNeighborInsideTheComposition() {
        val trace = KeyTouchEvidence
        for ((i, time) in listOf(100L, 200L, 300L, 620L).withIndex())
            trace.record(1, "abcd"[i], mapOf('x' to 12, 'z' to 2), time)
        val score = trace.snapshot("abcd", 650)
        assertEquals(listOf(12, 14, 14, 12), (0..3).map { score(it, 'x') })
        assertEquals(2, score(1, 'z'))
        assertEquals(0, score(2, 'a'))
        assertEquals(12, trace.snapshot("cd", 650)(0, 'x'))
    }

    @After fun reset() = KeyTouchEvidence.clear()

    @Test fun actualSizeAndOffsetDetermineWhichNeighborCanBenefit() {
        fun score(x: Float, y: Float, dx: Float, dy: Float, w: Float = 100f) =
            KeyTouchEvidence.score(x, y, 100f, 200f, dx, dy, w, 200f)
        assertEquals(0, score(50f, 100f, 100f, 0f))
        assertEquals(18, score(100f, 100f, 100f, 0f))
        assertEquals(0, score(99f, 100f, -100f, 0f))
        assertEquals(0, score(99f, 100f, 200f, 0f))
        assertTrue(score(90f, 100f, 100f, 0f, 150f) > score(90f, 100f, 100f, 0f, 50f))
        assertTrue(score(75f, 195f, 25f, 200f) > score(75f, 195f, -75f, 200f))
        assertEquals(0, score(90f, 100f, 100f, 0f, 0f))
    }

    @Test fun evidenceExpiresAndCannotCrossAnEditorOrAnotherCode() {
        val evidence = KeyTouchEvidence
        val scores = mutableMapOf('s' to 12)
        evidence.record(1, 'd', scores, 100)
        evidence.record(1, 'u', emptyMap(), 110)
        scores.clear()
        val frozen = evidence.snapshot("du", 120)
        assertEquals(12, frozen(0, 's'))
        assertEquals(0, frozen(1, 's'))
        assertEquals(0, evidence.snapshot("da", 120)(0, 's'))
        assertEquals(0, evidence.snapshot("du", 9000)(0, 's'))
        evidence.record(2, '6', mapOf('5' to 15), 130)
        assertEquals(0, evidence.snapshot("du6", 140)(0, 's'))
        assertEquals(15, evidence.snapshot("6", 140)(0, '5'))
        evidence.clear()
        assertEquals(0, evidence.snapshot("6", 150)(0, '5'))
        assertEquals(12, frozen(0, 's'))
    }
}
