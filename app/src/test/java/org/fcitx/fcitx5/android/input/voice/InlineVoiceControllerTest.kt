/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InlineVoiceControllerTest {
    private var now = 0L
    private val states = mutableListOf<InlineVoiceController.State>()
    private val partials = mutableListOf<String>()
    private val finals = mutableListOf<String>()
    private val levels = mutableListOf<Float>()

    private val listener = object : InlineVoiceController.Listener {
        override fun onState(state: InlineVoiceController.State) { states += state }
        override fun onPartial(text: String) { partials += text }
        override fun onFinal(text: String) { finals += text }
        override fun onLevel(level: Float) { levels += level }
    }

    private class FakeEngine : InlineVoiceController.Engine {
        var prepareCalls = 0
        var startCalls = 0
        var stopCalls = 0
        var cancelCalls = 0
        var releaseCalls = 0
        var ready: (() -> Unit)? = null
        var prepareError: ((Throwable) -> Unit)? = null
        var partial: ((String) -> Unit)? = null
        var finalCallback: ((String) -> Unit)? = null
        var error: ((Throwable) -> Unit)? = null
        var level: ((Float) -> Unit)? = null

        override fun prepare(onReady: () -> Unit, onError: (Throwable) -> Unit) {
            prepareCalls++
            ready = onReady
            prepareError = onError
        }

        override fun start(
            onPartial: (String) -> Unit,
            onFinal: (String) -> Unit,
            onError: (Throwable) -> Unit,
            onLevel: (Float) -> Unit,
        ) {
            startCalls++
            partial = onPartial
            finalCallback = onFinal
            error = onError
            level = onLevel
        }

        override fun stop() { stopCalls++ }
        override fun cancel() { cancelCalls++ }
        override fun release() { releaseCalls++ }
    }

    @Test
    fun preparingThenListeningAfterEngineReady() {
        val engine = FakeEngine()
        val controller = InlineVoiceController(engine, listener, clock = { now })
        controller.setPermissionGranted(true)
        controller.start()
        assertEquals(InlineVoiceController.Phase.PREPARING, controller.state.phase)
        engine.ready?.invoke()
        assertEquals(InlineVoiceController.Phase.LISTENING, controller.state.phase)
        assertEquals(1, engine.startCalls)
        assertEquals(InlineVoiceController.Notice.LISTENING, states.last().notice)
    }

    @Test
    fun toggleStopsAndFinalIsDelivered() {
        val engine = FakeEngine()
        val controller = InlineVoiceController(engine, listener, clock = { now })
        controller.setPermissionGranted(true)
        controller.start()
        engine.ready?.invoke()
        controller.toggle()
        assertEquals(InlineVoiceController.Phase.TRANSCRIBING, controller.state.phase)
        assertEquals(1, engine.stopCalls)
        engine.finalCallback?.invoke(" 你好 ")
        assertEquals(InlineVoiceController.Phase.IDLE, controller.state.phase)
        assertEquals(listOf("你好"), finals)
        assertEquals(InlineVoiceController.Notice.TRANSCRIBING, states[states.size - 2].notice)
    }

    @Test
    fun partialAndLevelReachListenerOnlyWhileListening() {
        val engine = FakeEngine()
        val controller = InlineVoiceController(engine, listener, clock = { now })
        controller.setPermissionGranted(true)
        controller.start()
        engine.ready?.invoke()
        engine.partial?.invoke("你")
        engine.level?.invoke(0.4f)
        controller.stop()
        engine.partial?.invoke("你")
        assertEquals(listOf("你"), partials)
        assertEquals(listOf(0.4f), levels)
    }

    @Test
    fun permissionMissingDoesNotPrepare() {
        val engine = FakeEngine()
        val controller = InlineVoiceController(engine, listener, clock = { now })
        controller.start()
        assertEquals(0, engine.prepareCalls)
        assertEquals(InlineVoiceController.Notice.PERMISSION_REQUIRED, controller.state.notice)
    }

    @Test
    fun unavailableKeyboardAbortsAndDisablesStart() {
        val engine = FakeEngine()
        val controller = InlineVoiceController(engine, listener, clock = { now })
        controller.setPermissionGranted(true)
        controller.setKeyboardAvailable(false)
        assertEquals(InlineVoiceController.Phase.UNAVAILABLE, controller.state.phase)
        controller.start()
        assertEquals(0, engine.prepareCalls)
        assertFalse(controller.state.canToggle)
        controller.setKeyboardAvailable(true)
        assertEquals(InlineVoiceController.Phase.IDLE, controller.state.phase)
    }

    @Test
    fun lifecycleChangeCancelsRecording() {
        val engine = FakeEngine()
        val controller = InlineVoiceController(engine, listener, clock = { now })
        controller.setPermissionGranted(true)
        controller.start()
        engine.ready?.invoke()
        controller.cancelForLifecycle()
        assertEquals(InlineVoiceController.Phase.IDLE, controller.state.phase)
        assertEquals(1, engine.cancelCalls)
        engine.finalCallback?.invoke("late")
        assertTrue(finals.isEmpty())
    }

    @Test
    fun recorderErrorResetsToIdleWithNotice() {
        val engine = FakeEngine()
        val controller = InlineVoiceController(engine, listener, clock = { now })
        controller.setPermissionGranted(true)
        controller.start()
        engine.ready?.invoke()
        engine.error?.invoke(IllegalStateException("mic"))
        assertEquals(InlineVoiceController.Phase.IDLE, controller.state.phase)
        assertEquals(InlineVoiceController.Notice.RECORD_FAILED, controller.state.notice)
        assertEquals("mic", controller.state.detail)
    }

    @Test
    fun emptyFinalProducesEmptyNoticeAndNoCommit() {
        val engine = FakeEngine()
        val controller = InlineVoiceController(engine, listener, clock = { now })
        controller.setPermissionGranted(true)
        controller.start()
        engine.ready?.invoke()
        engine.finalCallback?.invoke("   ")
        assertEquals(InlineVoiceController.Notice.EMPTY_RESULT, controller.state.notice)
        assertTrue(finals.isEmpty())
    }

    @Test
    fun emptyFinalFallsBackToLastPartial() {
        val engine = FakeEngine()
        val controller = InlineVoiceController(engine, listener, clock = { now })
        controller.setPermissionGranted(true)
        controller.start()
        engine.ready?.invoke()
        engine.partial?.invoke("你好")
        engine.finalCallback?.invoke("")
        assertEquals(InlineVoiceController.Phase.IDLE, controller.state.phase)
        assertEquals(listOf("你好"), finals)
        assertTrue(controller.state.notice == null)
    }

    @Test
    fun partialFallbackDoesNotLeakIntoNextSession() {
        val engine = FakeEngine()
        val controller = InlineVoiceController(engine, listener, clock = { now })
        controller.setPermissionGranted(true)
        controller.start()
        engine.ready?.invoke()
        engine.partial?.invoke("上一句")
        engine.finalCallback?.invoke("   ")
        assertEquals(listOf("上一句"), finals)
        controller.start()
        engine.ready?.invoke()
        engine.finalCallback?.invoke("")
        assertEquals(InlineVoiceController.Notice.EMPTY_RESULT, controller.state.notice)
        assertEquals(listOf("上一句"), finals)
    }

    @Test
    fun limitStopsCaptureWithNotice() {
        val engine = FakeEngine()
        val controller = InlineVoiceController(engine, listener, clock = { now })
        controller.setPermissionGranted(true)
        controller.start()
        engine.ready?.invoke()
        now = 120_000L
        val state = controller.tick()
        assertEquals(InlineVoiceController.Phase.TRANSCRIBING, state.phase)
        assertEquals(InlineVoiceController.Notice.LIMIT_REACHED, state.notice)
        assertEquals(1, engine.stopCalls)
    }

    @Test
    fun watchdogFailsWhenFinalNeverArrives() {
        val engine = FakeEngine()
        val controller = InlineVoiceController(engine, listener, clock = { now })
        controller.setPermissionGranted(true)
        controller.start()
        engine.ready?.invoke()
        controller.stop()
        now = 10_000L
        val state = controller.tick()
        assertEquals(InlineVoiceController.Phase.IDLE, state.phase)
        assertEquals(InlineVoiceController.Notice.TIMEOUT, state.notice)
    }

    @Test
    fun elapsedIsOnlyReportedWhileListening() {
        val engine = FakeEngine()
        val controller = InlineVoiceController(engine, listener, clock = { now })
        controller.setPermissionGranted(true)
        now = 1_000L
        controller.start()
        engine.ready?.invoke()
        now = 1_500L
        assertEquals(500L, controller.state.elapsedMs)
        controller.stop()
        assertEquals(0L, controller.state.elapsedMs)
    }

    @Test
    fun disposeReleasesEngineAndIgnoresLateCallbacks() {
        val engine = FakeEngine()
        val controller = InlineVoiceController(engine, listener, clock = { now })
        controller.setPermissionGranted(true)
        controller.start()
        engine.ready?.invoke()
        controller.dispose()
        engine.finalCallback?.invoke("late")
        assertTrue(finals.isEmpty())
        assertEquals(1, engine.releaseCalls)
        assertEquals(InlineVoiceController.Phase.UNAVAILABLE, controller.state.phase)
    }
}
