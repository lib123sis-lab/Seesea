/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */

package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.core.DebugBus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 首次打字延迟整改的纯 JVM 单测：打点时间线与预热账本的「顺序 + 幂等」。
 */
class StartupTraceTest {

    @Before
    fun setUp() {
        StartupTrace.resetForTesting()
        StartupTrace.enabled = false
        DebugBus.clear()
    }

    @After
    fun tearDown() {
        StartupTrace.resetForTesting()
        StartupTrace.enabled = false
        DebugBus.clear()
    }

    @Test
    fun timelineKeepsDeclarationOrder() {
        var now = 1_000L
        val timeline = StartupTimeline(nowMs = { now }, startedAtMs = 1_000L)
        now = 1_040L
        assertEquals(40L, timeline.mark("application"))
        now = 1_290L
        assertEquals(290L, timeline.mark("engine.ready"))
        assertEquals(listOf("application", "engine.ready"), timeline.stages())
    }

    @Test
    fun timelineReportsElapsedOfTheLastOccurrence() {
        var now = 5_000L
        val timeline = StartupTimeline(nowMs = { now }, startedAtMs = 5_000L)
        now = 5_100L
        timeline.mark("engine.ready")
        now = 5_700L
        timeline.mark("engine.ready")
        assertEquals(700L, timeline.elapsedOf("engine.ready"))
        assertNull(timeline.elapsedOf("missing"))
    }

    @Test
    fun timelineClearDropsHistory() {
        var now = 0L
        val timeline = StartupTimeline(nowMs = { now })
        now = 10L
        timeline.mark("a")
        timeline.clear()
        assertTrue(timeline.isEmpty())
    }

    @Test
    fun disabledTraceRecordsNothing() {
        StartupTrace.mark("application")
        assertTrue(StartupTrace.stages().isEmpty())
        assertEquals(0, DebugBus.size())
    }

    @Test
    fun enabledTraceWritesDebugBusAndKeepsOrder() {
        StartupTrace.enabled = true
        StartupTrace.mark("application")
        StartupTrace.mark("engine.prewarm")
        assertEquals(listOf("application", "engine.prewarm"), StartupTrace.stages())
        assertTrue(DebugBus.size() >= 2)
        assertTrue(
            DebugBus.snapshot().any { it.tag == StartupTrace.TAG && it.message.contains("engine.prewarm") }
        )
    }

    @Test
    fun markOnceIsIdempotentPerStage() {
        StartupTrace.enabled = true
        StartupTrace.markOnce("ime.firstInputView")
        StartupTrace.markOnce("ime.firstInputView")
        StartupTrace.markOnce("ime.firstCommit")
        assertEquals(listOf("ime.firstInputView", "ime.firstCommit"), StartupTrace.stages())
    }

    @Test
    fun resetForTestingAllowsTheSameStageAgain() {
        StartupTrace.enabled = true
        StartupTrace.markOnce("ime.firstCommit")
        StartupTrace.resetForTesting()
        StartupTrace.markOnce("ime.firstCommit")
        assertEquals(listOf("ime.firstCommit"), StartupTrace.stages())
    }

    @Test
    fun ledgerRunsEachStageOnce() {
        val ledger = WarmupLedger(listOf("a", "b"))
        assertTrue(ledger.begin("a"))
        assertFalse(ledger.begin("a"))
        assertTrue(ledger.begin("b"))
        assertTrue(ledger.isComplete())
    }

    @Test
    fun ledgerKeepsTheDeclaredOrderNotTheCallOrder() {
        val ledger = WarmupLedger(listOf("a", "b", "c"))
        ledger.begin("c")
        ledger.begin("a")
        assertEquals(listOf("c", "a"), ledger.started())
        assertEquals(listOf("b"), ledger.pending())
    }

    @Test
    fun ledgerRejectsUnknownStages() {
        val ledger = WarmupLedger(CandidateWarmup.STAGES)
        assertFalse(ledger.begin("not-a-stage"))
        assertTrue(ledger.started().isEmpty())
        assertEquals(CandidateWarmup.STAGES, ledger.pending())
    }

    @Test
    fun ledgerCoversEveryDeclaredWarmupStage() {
        val ledger = WarmupLedger(CandidateWarmup.STAGES)
        CandidateWarmup.STAGES.forEach { assertTrue(it, ledger.begin(it)) }
        assertTrue(ledger.isComplete())
        assertTrue(ledger.pending().isEmpty())
        assertEquals(CandidateWarmup.STAGES, ledger.started())
    }
}
