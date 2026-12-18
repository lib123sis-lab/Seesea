/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #34: space commits what the candidate strip shows. The strip has no separate highlight state
 * yet, so its first chip is the target; the rule lives in [SpaceCommitDecision] so it is testable
 * without the Android keyboard runtime.
 */
class SpaceCommitDecisionTest {

    @Test
    fun localChipWinsOverEverythingElse() {
        assertEquals(
            SpaceCommitDecision.Target.LOCAL_CHIP,
            SpaceCommitDecision.decide(
                localChip = "你好",
                engineCandidate = 3,
                typed = "nihao",
                chinese = true
            )
        )
    }

    @Test
    fun engineCandidateRequiresAnActiveComposition() {
        // A stale strip must not swallow a plain space after the composition has ended.
        assertEquals(
            SpaceCommitDecision.Target.PLAIN_SPACE,
            SpaceCommitDecision.decide(null, 0, "", chinese = true)
        )
        assertEquals(
            SpaceCommitDecision.Target.ENGINE_CANDIDATE,
            SpaceCommitDecision.decide(null, 3, "nihao", chinese = true)
        )
    }

    @Test
    fun latinBufferIsCommittedLiterally() {
        assertEquals(
            SpaceCommitDecision.Target.LITERAL_TEXT,
            SpaceCommitDecision.decide(null, null, "KFC", chinese = true)
        )
    }

    @Test
    fun secondSpaceNoLongerTurnsIntoAPeriod() {
        // G2: two space presses are two plain spaces; the removed tracker cannot produce "。".
        val first = SpaceCommitDecision.decide(null, null, "", chinese = true)
        val second = SpaceCommitDecision.decide(null, null, "", chinese = true)
        assertEquals(SpaceCommitDecision.Target.PLAIN_SPACE, first)
        assertEquals(SpaceCommitDecision.Target.PLAIN_SPACE, second)
    }

    @Test
    fun englishModeAlwaysKeepsTheNativeSpace() {
        assertEquals(
            SpaceCommitDecision.Target.PLAIN_SPACE,
            SpaceCommitDecision.decide("你好", 0, "hello", chinese = false)
        )
    }

    @Test
    fun asciiTextRuleFollowsTheListenerContract() {
        assertTrue(SpaceCommitDecision.isAsciiText("hhh"))
        assertTrue(SpaceCommitDecision.isAsciiText("abc123"))
        assertFalse(SpaceCommitDecision.isAsciiText("你好"))
        assertFalse(SpaceCommitDecision.isAsciiText(""))
        assertFalse(SpaceCommitDecision.isAsciiText("  "))
    }
}
