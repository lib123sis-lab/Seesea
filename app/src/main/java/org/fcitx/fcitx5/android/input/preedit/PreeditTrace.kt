/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.preedit

import org.fcitx.fcitx5.android.core.DebugBus
import timber.log.Timber

/**
 * P0-1 `preedit-trace` diagnostic for the "pinyin letters stay above the candidate bar after a
 * commit" report.
 *
 * The bug has several candidate causes (a stale engine echo that the guard did not swallow, a
 * guard window that expired, or a local nine-key preview that was never cleared), and they are
 * indistinguishable from a screen recording. Every state transition of the guard and of the
 * visible preview is therefore logged with the same fields, so one logcat dump answers which of
 * them happened.
 *
 * Two sinks are fed, both only while [enabled] is set:
 * - [Timber]: `[thread] class` tag, but the message itself starts with [TAG], so
 *   `adb logcat -v time | grep preedit-trace` is enough.
 * - [DebugBus]: the in-memory ring that the "crash & diagnostics" screen exports, for when
 *   logcat was already rotated.
 *
 * [PreeditTraceState] is deliberately separate from the logging so the invariant "a swallowed
 * stale preedit leaves no visible preview" can be asserted without an `InputConnection`.
 */
internal object PreeditTrace {
    const val TAG = "preedit-trace"

    /**
     * Gates both sinks. Set from `BuildConfig.DEBUG` when the service is created; release builds
     * keep the old silent behaviour. It is a plain flag so a future developer setting can flip it.
     */
    @Volatile
    var enabled: Boolean = false

    private val state = PreeditTraceState()

    /** Last preview text handed to the editor; empty after a guard hit. */
    val preview: String
        get() = state.preview

    /** True between a guard hit and the next one, i.e. the last guard decision was "swallow". */
    val guardHit: Boolean
        get() = state.guardHit

    /** The guard started expecting [preedit] to be echoed back. */
    fun record(preedit: String, now: Long = System.currentTimeMillis()) {
        state.record(preedit)
        emit(now, KIND_RECORD, preedit, committed = "", guardHit = false)
    }

    /** The guard matched [stalePreedit] and dropped it; the preview must be empty afterwards. */
    fun hit(
        stalePreedit: String,
        expected: Collection<String> = emptyList(),
        now: Long = System.currentTimeMillis()
    ) {
        state.hit(stalePreedit)
        val extra = "expectedCount=${expected.size}"
        emit(now, KIND_HIT, stalePreedit, committed = "", guardHit = true, extra = extra)
    }

    /** The guard was armed but did not match, or its window expired. */
    fun clear(reason: String, now: Long = System.currentTimeMillis()) {
        val preedit = state.lastPreedit
        state.clear()
        emit(now, KIND_CLEAR, preedit, committed = "", guardHit = false, extra = "reason=$reason")
    }

    /** A commit reached the editor; [previewAfter] is what the candidate strip still shows. */
    fun commit(
        committed: String,
        preeditBefore: String,
        previewAfter: String?,
        now: Long = System.currentTimeMillis()
    ) {
        state.commit(committed, previewAfter)
        emit(now, KIND_COMMIT, preeditBefore, committed, guardHit = false)
    }

    /** A non-empty preedit became (or is about to become) visible. No event when unchanged. */
    fun previewShown(preedit: String, now: Long = System.currentTimeMillis()) {
        val previous = state.preview
        state.previewShown(preedit)
        if (preedit.isEmpty() || preedit == previous) return
        emit(now, KIND_PREVIEW, preedit, committed = "", guardHit = false)
    }

    internal fun resetForTesting() {
        state.reset()
        enabled = false
    }

    private fun emit(
        timestamp: Long,
        kind: String,
        preedit: String,
        committed: String,
        guardHit: Boolean,
        extra: String = ""
    ) {
        if (!enabled) return
        val message = buildString(160) {
            append(TAG)
            append(" ts=").append(timestamp)
            append(" kind=").append(kind)
            append(" preeditLength=").append(preedit.length)
            append(" committedLength=").append(committed.length)
            append(" guardHit=").append(guardHit)
            append(" previewLength=").append(state.preview.length)
            if (extra.isNotEmpty()) append(' ').append(extra)
        }
        DebugBus.record(DebugBus.Level.INFO, TAG, message)
        Timber.tag(TAG).i(message)
    }

    private const val KIND_RECORD = "RECORD"
    private const val KIND_HIT = "HIT"
    private const val KIND_CLEAR = "CLEAR"
    private const val KIND_COMMIT = "COMMIT"
    private const val KIND_PREVIEW = "PREVIEW"
}

/**
 * Preview/guard bookkeeping for [PreeditTrace].
 *
 * Keeping it a plain class makes the P0-1 invariant testable: [hit] must empty [preview] so a
 * swallowed echo cannot leave letters above the candidate bar.
 */
internal class PreeditTraceState {
    var preview: String = ""
        private set

    var guardHit: Boolean = false
        private set

    var lastPreedit: String = ""
        private set

    fun record(preedit: String) {
        lastPreedit = preedit
        guardHit = false
    }

    fun hit(stalePreedit: String) {
        lastPreedit = stalePreedit
        preview = ""
        guardHit = true
    }

    fun clear() {
        lastPreedit = ""
        guardHit = false
    }

    fun commit(committed: String, previewAfter: String?) {
        lastPreedit = committed
        preview = previewAfter.orEmpty()
        guardHit = false
    }

    fun previewShown(preedit: String) {
        preview = preedit
        guardHit = false
    }

    fun reset() {
        preview = ""
        guardHit = false
        lastPreedit = ""
    }
}
