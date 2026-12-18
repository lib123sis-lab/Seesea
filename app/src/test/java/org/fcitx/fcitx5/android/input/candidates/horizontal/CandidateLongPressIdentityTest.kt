package org.fcitx.fcitx5.android.input.candidates.horizontal
import org.junit.Assert.*
import org.junit.Test
class CandidateLongPressIdentityTest {
    @Test fun retainedAndMovedCandidatesStayAvailable() {
        val texts = arrayOf("甲乙", "丙丁")
        val ids = intArrayOf(7, 9)
        assertTrue(CandidateLongPressIdentity.matches(0, 7, "甲乙", ids, texts))
        assertTrue(CandidateLongPressIdentity.matches(1, 7, "甲乙", intArrayOf(9, 7), texts.reversedArray()))
    }
    @Test fun removedOrReboundCandidateIsRejected() {
        assertFalse(CandidateLongPressIdentity.matches(-1, 7, "甲乙", intArrayOf(7), arrayOf("甲乙")))
        assertFalse(CandidateLongPressIdentity.matches(0, 7, "甲乙", intArrayOf(9), arrayOf("甲乙")))
        assertFalse(CandidateLongPressIdentity.matches(0, 7, "甲乙", intArrayOf(7), arrayOf("丙丁")))
        assertFalse(CandidateLongPressIdentity.matches(1, 7, "甲乙", intArrayOf(7), arrayOf("甲乙")))
    }
    @Test fun newRevisionCancelsOnlyInFlightTouch() {
        assertTrue(CandidateLongPressIdentity.touchCurrent(3, 3))
        assertFalse(CandidateLongPressIdentity.touchCurrent(3, 4))
    }

    @Test fun asyncRankChangesWaitForReleaseAndRenderOnce() {
        val gate = CandidateTouchGate()
        assertFalse(gate.deferRender())
        gate.begin(1, 2, "nihao", null, null)
        repeat(64) { assertTrue(gate.deferRender()) }
        assertTrue(gate.matches(1, 2, "nihao", null, null))
        assertTrue(gate.end())
        assertFalse(gate.deferRender())
        assertFalse(gate.end())
    }

    @Test fun changedInputOrCancelledGestureCannotCommitAnOldChip() {
        val gate = CandidateTouchGate()
        gate.begin(1, 2, "", "426", "gan")
        assertTrue(gate.matches(1, 2, "", "426", "gan"))
        assertFalse(gate.matches(1, 2, "", "426", "han"))
        assertFalse(gate.matches(1, 2, "", "4262", "gan"))
        assertFalse(gate.matches(1, 2, "a", "426", "gan"))
        assertFalse(gate.matches(2, 2, "", "426", "gan"))
        assertFalse(gate.matches(1, 3, "", "426", "gan"))
        assertFalse(gate.end())
        assertFalse(gate.matches(1, 2, "", "426", "gan"))
        gate.begin(2, 0, "", null, null)
        assertTrue(gate.matches(2, 0, "", null, null))
    }
}
