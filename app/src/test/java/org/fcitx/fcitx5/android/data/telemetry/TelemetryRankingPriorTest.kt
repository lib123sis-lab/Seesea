/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.telemetry

import org.fcitx.fcitx5.android.data.ranking.DefaultCandidateRanker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Item「输入统计闭环进排序」: the local commit log feeds a tiny per-layer prior.
 *
 * Everything here is pure JVM: an in-memory [TelemetryStore] stands in for `events.tsv`, and the
 * ranker is built directly instead of through [org.fcitx.fcitx5.android.data.ranking.InstalledCandidateRanker]
 * (which needs a real `Context`). The tests pin the contract the candidate layer relies on:
 * no data means exactly `0.0`, the prior is bounded by `MAX_TELEMETRY_PRIOR`, layers are
 * independent, and the switch can zero the whole term.
 */
class TelemetryRankingPriorTest {

    private class FakeStore : TelemetryStore {
        val lines = ArrayList<String>()
        var appendCalls = 0
        var replaceCalls = 0

        override fun append(lines: List<String>) {
            appendCalls++
            this.lines += lines
        }

        override fun replace(lines: List<String>) {
            replaceCalls++
            this.lines.clear()
            this.lines += lines
        }

        override fun readLines(): List<String> = lines.toList()

        override fun clear() {
            lines.clear()
        }
    }

    private fun telemetry(store: FakeStore = FakeStore(), enabled: () -> Boolean = { true }) =
        InputTelemetry(
            store = store,
            clock = { 1_000L },
            enabled = enabled,
            capacity = 20_000,
            batchSize = 1_000,
            dispatcher = { it() },
        )

    /** Records [count] commits whose chosen index repeats [indexFor] (negative means "not picked"). */
    private fun InputTelemetry.recordPicks(
        count: Int,
        layer: TelemetryLayer,
        indexFor: (Int) -> Int,
    ) {
        repeat(count) { i ->
            val index = indexFor(i)
            record(
                preeditLength = 4,
                topCandidateLength = 2,
                chosenIndex = index,
                layer = layer,
                committedLength = 2,
            )
        }
    }

    private fun ranker(
        telemetry: InputTelemetry,
        layer: String = DefaultCandidateRanker.LAYER_SENTENCE,
        enabled: () -> Boolean = { true },
    ): DefaultCandidateRanker = DefaultCandidateRanker(
        alignment = { _, _ -> 0.0 },
        clock = { 0L },
        telemetryPrior = { name -> telemetry.feedbackRanker().prior(name) },
        telemetryPositionPrior = { name, position ->
            telemetry.feedbackRanker().positionPrior(name, position)
        },
        telemetryEnabled = enabled,
    ).also { it.updateTelemetryLayer(layer) }

    @Test
    fun noDataYieldsExactlyZero() {
        val empty = telemetry().feedbackRanker()
        assertTrue(empty.isEmpty)
        assertEquals(0.0, empty.prior(TelemetryLayer.ENGINE.name), 0.0)
        assertEquals(0.0, empty.prior(TelemetryLayer.SENTENCE.name), 0.0)
        assertEquals(0.0, empty.positionPrior(TelemetryLayer.SENTENCE.name, 0), 0.0)

        val ranker = ranker(telemetry())
        assertEquals(0.0, ranker.telemetryTerm(), 0.0)
        // The score is byte-for-byte the no-telemetry kernel when nothing was recorded.
        assertEquals(
            DefaultCandidateRanker(alignment = { _, _ -> 0.0 }, clock = { 0L }).score("ni", "你"),
            ranker.score("ni", "你"),
            0.0,
        )
    }

    @Test
    fun topOneTapsRaiseTheLayerPrior() {
        val log = telemetry()
        log.recordPicks(400, TelemetryLayer.SENTENCE) { 0 }
        val prior = log.feedbackRanker().prior(TelemetryLayer.SENTENCE.name)
        assertTrue("prior=$prior must be positive", prior > 0.0)
        assertTrue("prior=$prior must stay small", prior <= 0.15)
        // 0.10 * 400/400 * 400/440 ~= 0.0909
        assertEquals(0.0909, prior, 0.002)
    }

    @Test
    fun fewSamplesAreSmoothed() {
        val short = telemetry()
        short.recordPicks(2, TelemetryLayer.SENTENCE) { 0 }
        val long = telemetry()
        long.recordPicks(400, TelemetryLayer.SENTENCE) { 0 }
        val quiet = short.feedbackRanker().prior(TelemetryLayer.SENTENCE.name)
        val loud = long.feedbackRanker().prior(TelemetryLayer.SENTENCE.name)
        assertTrue("quiet=$quiet must be well under loud=$loud", quiet < loud / 4)
        assertTrue(quiet >= 0.0)
    }

    @Test
    fun layersAreIndependent() {
        val log = telemetry()
        log.recordPicks(200, TelemetryLayer.ENGINE) { 0 }
        val feedback = log.feedbackRanker()
        assertTrue(feedback.prior(TelemetryLayer.ENGINE.name) > 0.0)
        assertEquals(0.0, feedback.prior(TelemetryLayer.SENTENCE.name), 0.0)

        // The ranker asks for the layer it was pointed at, so switching layers switches the prior.
        val ranker = ranker(telemetry().also { it.recordPicks(200, TelemetryLayer.ENGINE) { 0 } })
        assertEquals(0.0, ranker.telemetryTerm(DefaultCandidateRanker.LAYER_SENTENCE), 0.0)
        assertTrue(
            ranker.telemetryTerm(DefaultCandidateRanker.LAYER_ENGINE) > 0.0
        )
        ranker.updateTelemetryLayer(DefaultCandidateRanker.LAYER_ENGINE)
        assertTrue(ranker.telemetryTerm() > 0.0)
    }

    @Test
    fun switchOffZeroesBothTerms() {
        val log = telemetry().also { it.recordPicks(400, TelemetryLayer.SENTENCE) { 0 } }
        val off = ranker(log, enabled = { false })
        assertEquals(0.0, off.telemetryTerm(), 0.0)
        assertEquals(0.0, off.telemetryPositionTerm(0), 0.0)
        val on = ranker(log, enabled = { true })
        assertTrue(on.telemetryTerm() > 0.0)
        assertTrue(on.telemetryPositionTerm(0) > 0.0)
    }

    @Test
    fun perLayerSampleCapBoundsTheWork() {
        val log = telemetry()
        log.recordPicks(TelemetryFeedbackRanker.MAX_SAMPLES_PER_LAYER + 3_000, TelemetryLayer.SENTENCE) { 0 }
        val feedback = log.feedbackRanker()
        assertEquals(TelemetryFeedbackRanker.MAX_SAMPLES_PER_LAYER, feedback.samples(TelemetryLayer.SENTENCE.name))
        val prior = feedback.prior(TelemetryLayer.SENTENCE.name)
        assertTrue(prior.isFinite())
        assertTrue(prior <= TelemetryFeedbackRanker.MAX_PRIOR)
        assertTrue(prior >= -TelemetryFeedbackRanker.MAX_PRIOR)
    }

    @Test
    fun unpickedCommitsPullThePriorDownButNeverBelowTheFloor() {
        val log = telemetry().also { it.recordPicks(300, TelemetryLayer.SENTENCE) { -1 } }
        val prior = log.feedbackRanker().prior(TelemetryLayer.SENTENCE.name)
        assertTrue("prior=$prior must be negative", prior < 0.0)
        assertTrue(prior >= -TelemetryFeedbackRanker.MAX_PRIOR)

        // A hostile provider is clamped, so the kernel can never be swamped by the feedback term.
        val hostile = DefaultCandidateRanker(
            alignment = { _, _ -> 0.0 },
            clock = { 0L },
            telemetryPrior = { -5.0 },
        )
        assertEquals(-DefaultCandidateRanker.MAX_TELEMETRY_PRIOR, hostile.telemetryTerm(), 0.0)
        val overshoot = DefaultCandidateRanker(
            alignment = { _, _ -> 0.0 },
            clock = { 0L },
            telemetryPrior = { 5.0 },
        )
        assertEquals(DefaultCandidateRanker.MAX_TELEMETRY_PRIOR, overshoot.telemetryTerm(), 0.0)
    }

    @Test
    fun positionPriorFavoursTheSlotsUsersActuallyTap() {
        val log = telemetry().also { it.recordPicks(400, TelemetryLayer.SENTENCE) { 0 } }
        val feedback = log.feedbackRanker()
        val top = feedback.positionPrior(TelemetryLayer.SENTENCE.name, 0)
        val skipped = feedback.positionPrior(TelemetryLayer.SENTENCE.name, 2)
        assertTrue("top=$top must be positive", top > 0.0)
        assertTrue("skipped=$skipped must be negative", skipped < 0.0)
        assertTrue(top <= TelemetryFeedbackRanker.MAX_PRIOR)
        assertEquals(1.0, feedback.positionRate(TelemetryLayer.SENTENCE.name, 0) * 440.0 / 400.0, 0.01)
    }

    @Test
    fun scoreAtMovesNearTiesWithoutOverridingTheKernel() {
        val log = telemetry().also { it.recordPicks(400, TelemetryLayer.SENTENCE) { 0 } }
        val ranker = ranker(log)
        val base = ranker.score("ni", "你")
        val first = ranker.scoreAt("ni", "你", 0)
        val third = ranker.scoreAt("ni", "你", 2)
        assertTrue(first > base)
        assertTrue(third < base)
        assertTrue("first-base=${first - base}", first - base <= DefaultCandidateRanker.MAX_TELEMETRY_PRIOR + 1e-9)
        assertTrue("base-third=${base - third}", base - third <= DefaultCandidateRanker.MAX_TELEMETRY_PRIOR + 1e-9)
        assertEquals(0.0, ranker.scoreAt("ni", "你", -1) - base, 0.0)
    }

    @Test
    fun feedbackSnapshotIsCachedAndReadOnly() {
        val store = FakeStore()
        val log = telemetry(store).also { it.recordPicks(10, TelemetryLayer.SENTENCE) { 0 } }
        val before = store.appendCalls
        val first = log.feedbackRanker()
        assertNotNull(first)
        assertSame("no new events must reuse the snapshot", first, log.feedbackRanker())
        assertEquals(before, store.appendCalls)
        assertEquals(0, store.replaceCalls)

        // A new event invalidates the cached snapshot.
        log.recordPicks(1, TelemetryLayer.SENTENCE) { 0 }
        assertFalse(first === log.feedbackRanker())
    }
}
