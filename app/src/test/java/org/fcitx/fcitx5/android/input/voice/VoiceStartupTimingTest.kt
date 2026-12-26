// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.fcitx.fcitx5.android.input.voice.VoiceStartupTiming.Frame
import org.fcitx.fcitx5.android.input.voice.VoiceStartupTiming.Source
import org.fcitx.fcitx5.android.input.voice.VoiceStartupTiming.Stage
import org.junit.Assert.*
import org.junit.Test

class VoiceStartupTimingTest {
    private var now = 1_100L
    private val events = mutableListOf<VoiceStartupTiming.Event>()
    private val timing = VoiceStartupTiming({ now }) { events.add(it) }

    @Test fun coldCaptureCanOpenBeforeTheFirstFrameAndModel() {
        val request = timing.begin(1_000)
        request.captureReady()
        now = 1_124
        request.visible(Frame.COMMITTED)
        now = 3_012
        request.modelReady(Source.COLD)
        now = 3_256
        request.result(nonEmpty = false)
        now = 3_482
        request.result(nonEmpty = true)
        assertEquals(listOf(Stage.CAPTURE, Stage.PANEL, Stage.MODEL, Stage.FIRST_RESULT), events.map { it.stage })
        assertEquals(listOf(100L, 124L, 2012L, 2482L), events.map { it.ms })
        assertEquals(1, events.map { it.id }.distinct().size)
        assertEquals(Source.COLD, events[2].model)
        assertEquals(Frame.COMMITTED, events[1].frame)
    }

    @Test fun firstNonemptyPartialOrFinalIsReportedOnce() {
        val request = timing.begin()
        request.result(false)
        request.visible(Frame.DRAWN)
        request.visible(Frame.COMMITTED)
        request.captureReady()
        request.captureReady()
        request.modelReady(Source.PREWARMED)
        request.modelReady(Source.REUSED)
        now += 45
        request.result(true)
        now += 340
        request.result(true)
        assertEquals(4, events.size)
        assertEquals(Source.PREWARMED, events.single { it.stage == Stage.MODEL }.model)
        assertEquals(45L, events.single { it.stage == Stage.FIRST_RESULT }.ms)
    }

    @Test fun cancellationAndNewRequestRejectLateFrameAndDecoderCallbacks() {
        val cancelled = timing.begin()
        timing.cancel()
        cancelled.visible(Frame.COMMITTED)
        cancelled.captureReady()
        cancelled.result(true)
        val old = timing.begin()
        old.visible(Frame.DRAWN)
        val next = timing.begin()
        old.modelReady(Source.PREWARMED)
        old.result(true)
        next.visible(Frame.ALREADY_VISIBLE)
        next.modelReady(Source.REUSED)
        next.captureReady()
        assertEquals(4, events.size)
        assertNotEquals(events[0].id, events[1].id)
        assertEquals(Source.REUSED, events[2].model)
        assertTrue(events.none { it.stage == Stage.FIRST_RESULT })
    }

    @Test fun invalidOrAbsentRequestTimestampStartsAtTheCurrentMonotonicTime() {
        timing.begin(10_000).captureReady()
        val retry = timing.begin()
        now += 35
        retry.modelReady(Source.REUSED)
        assertEquals(listOf(0L, 35L), events.map { it.ms })
    }
}
