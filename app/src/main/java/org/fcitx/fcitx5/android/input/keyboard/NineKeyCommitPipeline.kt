/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import android.os.SystemClock

/**
 * Single entry point for everything that reaches the editor from the nine-key keyboard.
 *
 * PLAN3 G216: engine choices, local chips and prediction words used to be wired separately
 * (native `select`, [NineKeyLocalCandidates.commit], `CommitAction`, delete+mirror). Each path
 * had its own learning/refresh order, which is how "tap did nothing" and "prediction kept the
 * old reading" appeared. This class only owns the *decision* (what text, which code, which
 * source); the keyboard still performs the Android side effect.
 *
 * The nine-key undo feature was removed on request: the pipeline no longer keeps an undo stack,
 * so nothing here can revert a commit.
 *
 * The class is pure Kotlin and clock-injected so every rule below is unit-testable without a
 * device, Gradle or the engine.
 */
internal class NineKeyCommitPipeline(
    private val clock: () -> Long = { SystemClock.uptimeMillis() },
) {

    /** Where a committed string came from. Kept on the request so ranking/prediction can differ. */
    enum class Source {
        ENGINE_CHOICE,
        LOCAL_CHIP,
        PREDICTION,
    }

    /**
     * @property text the exact string that must reach the editor.
     * @property code the digit run that produced it; empty for predictions.
     * @property requestedAtMs clock value at request time (latency instrumentation).
     */
    data class CommitRequest(
        val text: String,
        val code: String,
        val source: Source,
        val requestedAtMs: Long,
    )

    private val gate = Any()
    private var dispatching = false

    /** Build a request for a word that comes from the engine / a local chip / a prediction. */
    fun request(text: String, code: String, source: Source): CommitRequest? {
        if (text.isBlank()) return null
        return CommitRequest(
            text = text,
            code = code,
            source = source,
            requestedAtMs = clock(),
        )
    }

    /**
     * G208: a prediction is only valid while a committed word exists as bigram context. The
     * caller passes the previous word; a blank context must not publish "predictions".
     */
    fun requestPrediction(previous: String?, text: String, code: String = ""): CommitRequest? {
        if (previous.isNullOrBlank()) return null
        return request(text, code, Source.PREDICTION)
    }

    /** G230: a tap that arrives while the previous commit is still running is refused. */
    fun dispatch(request: CommitRequest, commit: (CommitRequest) -> Unit): Boolean {
        synchronized(gate) {
            if (dispatching) return false
            dispatching = true
        }
        return try {
            commit(request)
            true
        } finally {
            synchronized(gate) { dispatching = false }
        }
    }
}
