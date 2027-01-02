/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

/** Coalesces previews for a single recording. Late hypotheses cannot update the next recording. */
internal abstract class VoiceResultListener(
    private val draft: VoiceRecordingDraft,
    private val attempt: VoiceStartupTiming.Request,
    private val valid: () -> Boolean,
    private val autoPunctuation: () -> Boolean,
    private val clearPendingPartial: () -> Unit,
    private val showCompleted: () -> Unit,
    private val schedule: () -> Unit,
    private val recordVoiceFailure: (String, Throwable) -> Unit,
) : VoiceRecognitionListener {
    protected fun append(hypothesis: String) {
        if (!valid()) return
        try {
            clearPendingPartial()
            val changed = draft.append(hypothesis, autoPunctuation)
            attempt.result(nonEmpty = changed)
            showCompleted()
        } catch (t: Throwable) {
            recordVoiceFailure("result", t)
        }
    }

    override fun onPartialResult(hypothesis: String?) {
        if (!valid()) return
        try {
            val update = draft.preview(hypothesis)
            if (update == VoiceRecordingDraft.Update.IGNORED) return
            attempt.result(nonEmpty = true)
            if (update == VoiceRecordingDraft.Update.SCHEDULE) {
                schedule()
            }
        } catch (t: Throwable) {
            recordVoiceFailure("partial", t)
        }
    }
    override fun onResult(hypothesis: String?) = append(hypothesis.orEmpty())
}
