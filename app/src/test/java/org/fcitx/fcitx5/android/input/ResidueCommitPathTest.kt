// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import org.fcitx.fcitx5.android.input.preedit.CommitRemainderPlanner
import org.fcitx.fcitx5.android.input.preedit.LatinPreeditNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Residue audit (see `RESIDUE-AUDIT.md`): the commit path must always end in a host transition, and
 * a partial commit must leave only the *still typed* pinyin composed. These cases pin the pure
 * decision layer that `FcitxInputMethodService.commitText` drives; no Android needed.
 */
class ResidueCommitPathTest {

    /**
     * Audit item #8: a word picked from the end of the composition ("输出" out of `候选shuchu`)
     * consumes `shu chu`, so nothing may be re-seated — otherwise the next frame is ranked from the
     * already committed pinyin and the strip keeps offering 「候选输出」.
     */
    @Test
    fun nonHeadCommitKeepsTheAlreadyTypedTail() {
        val plan = CommitRemainderPlanner.plan("候选shuchu", "输出")
        assertEquals("", plan.remainder)
        assertFalse(plan.reseat)
        assertEquals("consumed", plan.reason)
        assertEquals(listOf(CommitRemainderPlanner.Op.Finish), plan.ops)
    }

    @Test
    fun partiallyConsumedTailIsTrimmedInsteadOfDropped() {
        val plan = CommitRemainderPlanner.plan("候选shuchu", "输")
        assertEquals("chu", plan.remainder)
        assertTrue(plan.reseat)
        assertEquals("partial", plan.reason)
        assertEquals(
            listOf(CommitRemainderPlanner.Op.SetComposing("chu")),
            plan.ops
        )
    }

    /**
     * Control for the fix above: when the payload also carries Han text that was already inside
     * the preedit (`候选输出` out of `候选shuchu`), the consumption cannot be determined; the old
     * "seat the whole tail" behaviour is preserved rather than silently dropping live pinyin.
     */
    @Test
    fun unmappedCommitStillSeatsTheRemainder() {
        val plan = CommitRemainderPlanner.plan("候选shuchu", "候选输出")
        assertEquals("shuchu", plan.remainder)
        assertTrue(plan.reseat)
        assertEquals("partial", plan.reason)
        assertEquals(
            listOf(CommitRemainderPlanner.Op.SetComposing("shuchu")),
            plan.ops
        )
    }

    /**
     * Audit item #8 (second half): digits and uppercase pinyin cannot be re-seated, but they must
     * reach the "finish" branch so the service's engine reset runs — losing the remainder is
     * acceptable, keeping it in the engine is not.
     */
    @Test
    fun digitOrUppercaseTailsFallBackToFinish() {
        for ((preedit, committed) in listOf(
            "ni3hao" to "你好",
            "Nihao" to "你好",
            "ni-hao" to "你"
        )) {
            val plan = CommitRemainderPlanner.plan(preedit, committed)
            assertFalse("$preedit must not be re-seated", plan.reseat)
            assertEquals("unknown", plan.reason)
            assertEquals(listOf(CommitRemainderPlanner.Op.Finish), plan.ops)
        }
    }

    /**
     * Audit item #5: the service only takes the `finishComposing` branch (which resets the engine
     * directly) when the normalized payload equals the *raw* composition; libime's spaced form
     * therefore falls through to the partial branch, which must close and reset as well.
     */
    @Test
    fun commitPlanOnlyFinishesWhenThePayloadEqualsTheComposition() {
        val same = LatinPreeditNormalizer.commitPlan(
            text = "nihao",
            cursor = -1,
            hasComposition = true,
            composingText = "nihao",
            nineKeyLocalPreedit = false
        )
        assertEquals("nihao", same.payload)
        assertTrue(same.finishComposing)

        val spaced = LatinPreeditNormalizer.commitPlan(
            text = "nihao",
            cursor = -1,
            hasComposition = true,
            composingText = "ni hao",
            nineKeyLocalPreedit = false
        )
        assertEquals("nihao", spaced.payload)
        assertFalse(spaced.finishComposing)

        val nineKey = LatinPreeditNormalizer.commitPlan(
            text = "ni hao",
            cursor = -1,
            hasComposition = true,
            composingText = "ni hao",
            nineKeyLocalPreedit = true
        )
        assertEquals("ni hao", nineKey.payload)
        assertFalse(nineKey.finishComposing)
    }

    /**
     * No commit may produce a plan without a host transition: the service runs `ops` verbatim and
     * treats an empty plan as "the host composition stays open", which is exactly the residue.
     */
    @Test
    fun everyPlanEndsInExactlyOneHostTransition() {
        val cases = listOf(
            "houxuanshuchu" to "候选",
            "houxuan" to "候选",
            "候选shuchu" to "输出",
            "ni'hao" to "你",
            "ni3hao" to "你好",
            "KFC" to "KFC",
            "你好shijie" to "世界"
        )
        for ((preedit, committed) in cases) {
            val plan = CommitRemainderPlanner.plan(preedit, committed)
            assertEquals("$preedit/$committed", 1, plan.ops.size)
            if (plan.reseat) {
                val op = plan.ops.single()
                assertTrue("$preedit must re-seat a non-empty remainder", op is CommitRemainderPlanner.Op.SetComposing)
                assertTrue(plan.remainder.isNotEmpty())
            } else {
                assertEquals(listOf(CommitRemainderPlanner.Op.Finish), plan.ops)
                assertEquals("", plan.remainder)
            }
        }
    }

    /** A delimiter-preserving composition must re-seat the tail with the same delimiters. */
    @Test
    fun delimitedRemainderIsReseatedWithTheDelimiter() {
        val plan = CommitRemainderPlanner.plan("ni'hao", "你")
        assertEquals("hao", plan.remainder)
        assertTrue(plan.reseat)
        assertEquals(listOf(CommitRemainderPlanner.Op.SetComposing("hao")), plan.ops)
    }
}
