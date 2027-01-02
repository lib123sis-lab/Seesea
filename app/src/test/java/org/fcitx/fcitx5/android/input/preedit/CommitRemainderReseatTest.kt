/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: 2026 小企鹅输入法 contributors
 */
package org.fcitx.fcitx5.android.input.preedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Task A regression: after a 26-key candidate commit the leftover pinyin must be seated back into
 * the host composition, so the engine re-queries from the remaining code.
 *
 * Device report: typing `houxuanshuchu` and picking 候选 left the engine composing the whole
 * string, and the strip/expanded list kept offering 候选输出/候选数出. The commit path itself is
 * covered by `CommitPreeditGuardTest`; this test pins the *ordering of host calls* with a recording
 * sink, because the bug is an ordering/state bug, not an arithmetic one.
 */
class CommitRemainderReseatTest {
    @Test
    fun mergePartialSelectionOnlyOnce() {
        assertEquals("成龙", CommitRemainderPlanner.mergePending("成", "成龙", true))
        assertEquals("我爱你", CommitRemainderPlanner.mergePending("我", "我爱你", true))
        assertEquals("哈哈", CommitRemainderPlanner.mergePending("哈", "哈哈", true))
        assertEquals("妈妈", CommitRemainderPlanner.mergePending("妈", "妈", true))
        assertEquals("人人都好", CommitRemainderPlanner.mergePending("人", "人都好", false))
        assertEquals("北京", CommitRemainderPlanner.mergePending("北", "京", true))
    }


    @Test
    fun successivePausedPicksAccumulateOnlyInsideOneComposition() {
        val planner = CommitRemainderPlanner
        val first = planner.writtenPrefix("", "多", "多mei ni ka", "meinika")
        val two = planner.writtenPrefix(first, "梅", "多梅ni ka", "nika")
        assertEquals("尼卡", "多梅尼卡".removePrefix(two))
        val three = planner.writtenPrefix(first, "梅尼", "多梅尼ka", "ka")
        assertEquals("卡", "多梅尼卡".removePrefix(three))
        assertEquals("多梅尼卡", first + planner.mergePending("梅", "多梅尼卡".removePrefix(first), true))
        assertEquals("哈哈", planner.writtenPrefix("哈", "哈", "哈哈ha", "ha"))
        assertEquals("梅", planner.writtenPrefix(first, "梅", "梅ni ka", "nika"))
        assertEquals("", planner.writtenPrefix(three, "卡", "多梅尼卡", ""))
    }

    private val t0 = 1_000_000L

    /** Records what the service would have sent to `InputConnection`. */
    private class RecordingSink : CommitRemainderPlanner.ComposingSink {
        val calls = ArrayList<String>()

        override fun setComposingText(text: String, cursor: Int) {
            calls += "setComposingText($text,$cursor)"
        }

        override fun finishComposingText() {
            calls += "finishComposingText()"
        }
    }

    @Before
    fun setUp() {
        PreeditLifecycle.resetForTesting()
    }

    // ---- planner: which pinyin survived the commit ------------------------------------------

    @Test
    fun panelOnlyTypingExtendsTheHostedRemainderWithoutAcceptingStaleComposition() {
        assertEquals("youkongma", CommitRemainderPlanner.appendedPanelSpelling("youkongm", "you'kong'ma", 1))
        assertEquals("youkongma", CommitRemainderPlanner.appendedPanelSpelling("youkong", "you kong ma", 2))
        assertEquals(null, CommitRemainderPlanner.appendedPanelSpelling("youkongm", "you'kong'ma", 0))
        assertEquals(null, CommitRemainderPlanner.appendedPanelSpelling("youkong", "you kong ma", 1))
        assertEquals(null, CommitRemainderPlanner.appendedPanelSpelling("youkongm", "你现在youkongma", 1))
        assertEquals(null, CommitRemainderPlanner.appendedPanelSpelling("youkongm", "nixianzaiyoukongma", 12))
    }

    @Test
    fun spacedPreeditKeepsRemainingSyllables() {
        val plan = CommitRemainderPlanner.plan("hou xuan shu chu", "候选")

        assertTrue(plan.reseat)
        assertEquals("shu chu", plan.remainder)
        assertEquals(listOf(CommitRemainderPlanner.Op.SetComposing("shu chu")), plan.ops)
    }

    @Test
    fun continuousPreeditKeepsRemainingLetters() {
        val plan = CommitRemainderPlanner.plan("houxuanshuchu", "候选")

        assertTrue(plan.reseat)
        assertEquals("shuchu", plan.remainder)
    }

    @Test
    fun fullCommitClosesTheComposition() {
        val plan = CommitRemainderPlanner.plan("hou xuan", "候选")

        assertFalse(plan.reseat)
        assertEquals("", plan.remainder)
        assertEquals(listOf(CommitRemainderPlanner.Op.Finish), plan.ops)
        assertEquals("consumed", plan.reason)
    }

    @Test
    fun englishCommitIsNotReseated() {
        val plan = CommitRemainderPlanner.plan("hello", "hello")

        assertFalse(plan.reseat)
        assertEquals(listOf(CommitRemainderPlanner.Op.Finish), plan.ops)
    }

    @Test
    fun commitWithoutPreeditClosesTheComposition() {
        val plan = CommitRemainderPlanner.plan("", "候选")

        assertFalse(plan.reseat)
        assertEquals("no-preedit", plan.reason)
    }

    @Test
    fun digitsAreNotTreatedAsPinyin() {
        val plan = CommitRemainderPlanner.plan("9364", "候选")

        assertFalse(plan.reseat)
        assertEquals("unknown", plan.reason)
    }

    @Test
    fun consumedSyllablesCountHanCharacters() {
        assertEquals(2, CommitRemainderPlanner.consumedSyllables("候选"))
        assertEquals(4, CommitRemainderPlanner.consumedSyllables("候选输出"))
        assertEquals(2, CommitRemainderPlanner.consumedSyllables("候选abc"))
        assertEquals(0, CommitRemainderPlanner.consumedSyllables("hello"))
    }

    @Test
    fun continuousRunIsSegmentedIntoSyllables() {
        assertEquals(
            listOf("hou", "xuan", "shu", "chu"),
            CommitRemainderPlanner.syllablesOf("houxuanshuchu")
        )
        assertEquals(
            listOf("ni", "bu", "shi"),
            CommitRemainderPlanner.syllablesOf("ni bu shi")
        )
    }

    // ---- host call ordering -----------------------------------------------------------------

    @Test
    fun partialCommitSendsRemainderAsComposingText() {
        val sink = RecordingSink()

        CommitRemainderPlanner.execute(
            CommitRemainderPlanner.plan("hou xuan shu chu", "候选"),
            sink
        )

        assertEquals(listOf("setComposingText(shu chu,1)"), sink.calls)
    }

    @Test
    fun emptyRemainderFinishesComposingText() {
        val sink = RecordingSink()

        CommitRemainderPlanner.execute(
            CommitRemainderPlanner.plan("hou xuan", "候选"),
            sink
        )

        assertEquals(listOf("finishComposingText()"), sink.calls)
    }

    // ---- lifecycle: the re-seated remainder must not be dropped as stale --------------------

    @Test
    fun reseatedRemainderIsVisibleAfterCommit() {
        PreeditLifecycle.commit(listOf("hou xuan shu chu"), t0)

        // Before the re-seat the whole old composition is still armed as an echo.
        assertFalse(
            PreeditLifecycle.enginePreeditVisible("hou xu an shu chu", now = t0 + 10)
        )

        PreeditLifecycle.markSeatedRemainder("shu chu")
        PreeditLifecycle.onCompositionApplied("shu chu")

        val renderGeneration = PreeditLifecycle.currentGeneration
        assertFalse(PreeditLifecycle.isStale(renderGeneration))
        assertTrue(
            PreeditLifecycle.enginePreeditVisible(
                "shu chu",
                renderGeneration = renderGeneration,
                now = t0 + 20
            )
        )
        assertFalse(
            PreeditLifecycle.refusesPreedit("shu chu", now = t0 + 20)
        )
    }

    @Test
    fun staleFullFrameStaysSuppressedAfterReseat() {
        PreeditLifecycle.commit(listOf("hou xuan shu chu"), t0)
        PreeditLifecycle.markSeatedRemainder("shu chu")
        PreeditLifecycle.onCompositionApplied("shu chu")

        assertFalse(
            PreeditLifecycle.enginePreeditVisible("houxuan shuchu", now = t0 + 30)
        )
    }

    @Test
    fun commitForgetsThePreviousSeatedRemainder() {
        PreeditLifecycle.markSeatedRemainder("shu chu")
        PreeditLifecycle.onCompositionApplied("shu chu")

        PreeditLifecycle.commit(listOf("输出"), t0)

        assertEquals("", PreeditLifecycle.seatedRemainderText)
        assertFalse(
            PreeditLifecycle.enginePreeditVisible("shu chu", now = t0 + 40)
        )
    }

    @Test
    fun newInputSessionForgetsTheSeatedRemainder() {
        PreeditLifecycle.markSeatedRemainder("shu chu")
        PreeditLifecycle.onCompositionApplied("shu chu")

        PreeditLifecycle.onInputStart(t0)

        assertEquals("", PreeditLifecycle.seatedRemainderText)
        assertFalse(PreeditLifecycle.enginePreeditVisible("shu chu", now = t0 + 50))
    }

    @Test fun onlyTheWrittenPrefixMayBeRemovedFromThePanel() {
        assertEquals("haoni", CommitRemainderPlanner.panelSpelling("你hao ni", "你"))
        assertEquals("haoni", CommitRemainderPlanner.panelSpelling("hao'ni", "你"))
        assertEquals(null, CommitRemainderPlanner.panelSpelling("你hao ni", ""))
        assertEquals(null, CommitRemainderPlanner.panelSpelling("您hao ni", "你"))
        assertEquals(null, CommitRemainderPlanner.panelSpelling("你你hao ni", "你"))
        assertEquals(null, CommitRemainderPlanner.panelSpelling("你hao2", "你"))
        assertEquals(null, CommitRemainderPlanner.panelSpelling("你", "你"))
    }

    @Test fun addingKeysAfterPartialSelectionStillRequiresDispatchEvidence() {
        val spelling = requireNotNull(CommitRemainderPlanner.panelSpelling("你hao ni", "你"))
        assertEquals(null, CommitRemainderPlanner.appendedPanelSpelling("hao", spelling, 1))
        assertEquals("haoni", CommitRemainderPlanner.appendedPanelSpelling("hao", spelling, 2))
        assertEquals(null, CommitRemainderPlanner.appendedPanelSpelling("hai", spelling, 2))
    }
    @Test fun segmentationIsBoundedOnLongAmbiguousInput() {
        assertEquals(null, CommitRemainderPlanner.syllablesOf("an".repeat(2048) + "p"))
        assertEquals(List(2048) { "an" }, CommitRemainderPlanner.syllablesOf("an".repeat(2048)))
        assertEquals(listOf("xian", "an"), CommitRemainderPlanner.syllablesOf("xianan"))
    }
}
