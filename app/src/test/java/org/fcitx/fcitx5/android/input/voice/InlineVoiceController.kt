/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.fcitx.fcitx5.android.core.DebugBus

/**
 * P-inline: state machine for dictation on an extra keyboard row.
 *
 * This class intentionally has no Android, view or service dependency. The host supplies a
 * [Engine] (model preparation + recorder) and receives state/partial/final callbacks. That keeps
 * the timing and cancellation rules unit-testable on the JVM and lets the row decide how to render
 * the short status text.
 *
 * Lifecycle contract:
 * - [setKeyboardAvailable] must be called whenever the input session becomes usable/lost.
 * - [setPermissionGranted] must reflect RECORD_AUDIO; permission is never requested here.
 * - [tick] must be called by the row every ~250 ms while a recording is active.
 * - [dispose] releases a prepared engine. It is safe to call more than once.
 *
 * Threading: all methods are expected on the main thread. [Engine] callbacks may arrive on another
 * thread; they are guarded by [generation] but the host should still marshal to main before
 * touching views.
 */
internal class InlineVoiceController(
    private val engine: Engine?,
    private val listener: Listener,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val limitMs: Long = 120_000L,
    private val watchdogMs: Long = 10_000L,
) {
    enum class Phase { IDLE, PREPARING, LISTENING, TRANSCRIBING, UNAVAILABLE }

    enum class Notice {
        PREPARING,
        LISTENING,
        TRANSCRIBING,
        PERMISSION_REQUIRED,
        UNAVAILABLE,
        LIMIT_REACHED,
        TIMEOUT,
        MODEL_FAILED,
        RECORD_FAILED,
        EMPTY_RESULT,
    }

    data class State(
        val phase: Phase,
        val notice: Notice? = null,
        val detail: String? = null,
        val elapsedMs: Long = 0L,
    ) {
        val canToggle: Boolean get() = phase != Phase.UNAVAILABLE
        val canStop: Boolean get() = phase == Phase.PREPARING || phase == Phase.LISTENING
    }

    interface Listener {
        fun onState(state: State)
        fun onPartial(text: String)

        /** Final text. The host commits it directly; the controller never inserts it itself. */
        fun onFinal(text: String)
        fun onLevel(level: Float)
    }

    /**
     * Host adapter. Implementations may be Android-backed; they must not retain a view.
     * [prepare] is called once per start, [start] only after [prepare] succeeded.
     */
    interface Engine {
        /**
         * Watchdog for the final result after [InlineVoiceController.stop]. Streaming engines
         * finish within seconds; an engine that decodes the whole utterance afterwards may need
         * proportionally longer, so it overrides this instead of hitting [Notice.TIMEOUT].
         */
        val finalDecodeTimeoutMs: Long? get() = null

        fun prepare(onReady: () -> Unit, onError: (Throwable) -> Unit)
        fun start(
            onPartial: (String) -> Unit,
            onFinal: (String) -> Unit,
            onError: (Throwable) -> Unit,
            onLevel: (Float) -> Unit,
        )

        /** Ask for a final result; the engine should still call `onFinal`. */
        fun stop()

        /** Abandon the current utterance without committing anything. */
        fun cancel()
        fun release()
    }

    private var generation = 0L
    private var phase: Phase = if (engine == null) Phase.UNAVAILABLE else Phase.IDLE
    private var permissionGranted = false
    private var keyboardAvailable = true
    private var startedAt = -1L
    private var watchdogAt = 0L
    private var lastNotice: Notice? = null
    private var lastDetail: String? = null

    /**
     * Last non-empty partial reported by the engine. Some engines finish with an empty result
     * after streaming text; the host commits this text instead of telling the user nothing was
     * recognized right after they saw the transcript.
     */
    private var lastPartial = ""
    private var disposed = false

    val state: State get() = snapshot()

    fun setKeyboardAvailable(available: Boolean) {
        if (keyboardAvailable == available) return
        keyboardAvailable = available
        if (!available) {
            abort()
            emit(Phase.UNAVAILABLE, Notice.UNAVAILABLE)
        } else if (phase == Phase.UNAVAILABLE) {
            emit(if (engine == null) Phase.UNAVAILABLE else Phase.IDLE)
        }
    }

    fun setPermissionGranted(granted: Boolean) {
        permissionGranted = granted
        if (!granted && (phase == Phase.PREPARING || phase == Phase.LISTENING)) {
            abort()
            emit(Phase.IDLE, Notice.PERMISSION_REQUIRED)
        }
    }

    fun toggle() {
        when (phase) {
            Phase.IDLE -> start()
            Phase.PREPARING, Phase.LISTENING, Phase.TRANSCRIBING -> stop()
            Phase.UNAVAILABLE -> emit(Phase.UNAVAILABLE, Notice.UNAVAILABLE)
        }
    }

    fun start() {
        if (engine == null || disposed) {
            emit(Phase.UNAVAILABLE, Notice.UNAVAILABLE)
            return
        }
        if (phase == Phase.PREPARING || phase == Phase.LISTENING || phase == Phase.TRANSCRIBING) return
        if (!keyboardAvailable) {
            emit(Phase.UNAVAILABLE, Notice.UNAVAILABLE)
            return
        }
        if (!permissionGranted) {
            emit(Phase.IDLE, Notice.PERMISSION_REQUIRED)
            return
        }
        val token = ++generation
        phase = Phase.PREPARING
        emit(Phase.PREPARING, Notice.PREPARING)
        engine.prepare(
            onReady = {
                if (token == generation && !disposed) beginListening(token)
            },
            onError = {
                if (token == generation && !disposed) fail(Notice.MODEL_FAILED, it)
            },
        )
    }

    fun stop() {
        when (phase) {
            Phase.PREPARING -> {
                generation++
                engine?.cancel()
                emit(Phase.IDLE)
            }
            Phase.LISTENING -> stopCapturing(limitReached = false)
            Phase.TRANSCRIBING -> Unit
            Phase.IDLE, Phase.UNAVAILABLE -> Unit
        }
    }

    /** Returns the current state and enforces the 120 s limit and the final-result watchdog. */
    fun tick(): State {
        if (phase == Phase.LISTENING && startedAt >= 0 && clock() - startedAt >= limitMs) {
            stopCapturing(limitReached = true)
        } else if (phase == Phase.TRANSCRIBING && watchdogAt > 0 && clock() >= watchdogAt) {
            fail(Notice.TIMEOUT, null)
        }
        return snapshot()
    }

    fun onPartial(text: String) {
        if (disposed || text.isBlank() || phase != Phase.LISTENING) return
        lastPartial = text
        listener.onPartial(text)
    }

    fun onFinal(text: String) {
        if (disposed) return
        if (phase != Phase.LISTENING && phase != Phase.TRANSCRIBING) return
        generation++
        phase = Phase.IDLE
        startedAt = -1L
        watchdogAt = 0L
        val normalized = text.trim()
        // Some engines stream partials and then finish with an empty string. Commit the last
        // partial instead of showing "no text recognized" after the user already saw the text.
        val committed = normalized.ifEmpty { lastPartial.trim() }
        lastPartial = ""
        emit(Phase.IDLE, if (committed.isEmpty()) Notice.EMPTY_RESULT else null)
        if (committed.isNotEmpty()) listener.onFinal(committed)
    }

    fun onError(error: Throwable) {
        if (disposed) return
        if (phase == Phase.LISTENING || phase == Phase.TRANSCRIBING) fail(Notice.RECORD_FAILED, error)
    }

    /** Input field changed or screen turned off: drop audio and return to idle. */
    fun cancelForLifecycle() {
        abort()
        emit(if (engine == null || !keyboardAvailable) Phase.UNAVAILABLE else Phase.IDLE)
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        generation++
        engine?.cancel()
        engine?.release()
        phase = Phase.UNAVAILABLE
    }

    private fun beginListening(token: Long) {
        if (token != generation || disposed) return
        phase = Phase.LISTENING
        startedAt = clock()
        watchdogAt = 0L
        lastPartial = ""
        emit(Phase.LISTENING, Notice.LISTENING)
        engine?.start(
            onPartial = { if (token == generation) onPartial(it) },
            onFinal = { if (token == generation) onFinal(it) },
            onError = { if (token == generation) onError(it) },
            onLevel = { if (token == generation && phase == Phase.LISTENING) listener.onLevel(it) },
        )
    }

    private fun stopCapturing(limitReached: Boolean) {
        if (phase != Phase.LISTENING) return
        phase = Phase.TRANSCRIBING
        watchdogAt = clock() + (engine?.finalDecodeTimeoutMs ?: watchdogMs)
        emit(Phase.TRANSCRIBING, if (limitReached) Notice.LIMIT_REACHED else Notice.TRANSCRIBING)
        engine?.stop()
    }

    private fun abort() {
        generation++
        engine?.cancel()
        lastPartial = ""
        phase = if (engine == null || !keyboardAvailable) Phase.UNAVAILABLE else Phase.IDLE
        startedAt = -1L
        watchdogAt = 0L
    }

    private fun fail(notice: Notice, error: Throwable?) {
        generation++
        engine?.cancel()
        phase = if (engine == null) Phase.UNAVAILABLE else Phase.IDLE
        startedAt = -1L
        watchdogAt = 0L
        emit(phase, notice, error?.message)
    }

    private fun emit(phase: Phase, notice: Notice? = null, detail: String? = null) {
        this.phase = phase
        lastNotice = notice
        lastDetail = detail
        listener.onState(snapshot())
        DebugBus.record(
            DebugBus.Level.INFO,
            "voice.emit",
            "phase=${phase.name} notice=${notice?.name ?: "-"} detail=${detail?.take(80) ?: "-"}",
        )
    }

    private fun snapshot(): State {
        val elapsed = if (phase == Phase.LISTENING && startedAt >= 0) {
            (clock() - startedAt).coerceAtLeast(0L)
        } else {
            0L
        }
        return State(phase, lastNotice, lastDetail, elapsed)
    }
}
