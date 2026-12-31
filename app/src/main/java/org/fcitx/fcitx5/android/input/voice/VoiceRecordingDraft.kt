// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/** One decoder stream. Only the current generation may consume or change its session draft. */
@androidx.annotation.Keep // Do not narrow callback parameters to VoiceWindow's generated lambdas.
internal class VoiceRecordingDraft(
    private val session: VoiceDictationSession,
    private val language: String
) {
    enum class Update { IGNORED, SCHEDULE, REPLACED }

    val token = session.generation
    private val start = session.completed.length
    private val decoder = VoiceHypotheses(start)

    fun preview(hypothesis: String?): Update {
        if (token != session.generation) return Update.IGNORED
        return queue(decoder.preview(hypothesis, session.pendingPartial))
    }

    // One pending partial is also the scheduling flag. Newer results replace it in place.
    internal fun queue(partial: String?): Update {
        if (token != session.generation || partial == null) return Update.IGNORED
        val first = session.pendingPartial == null
        session.pendingPartial = partial
        return if (first) Update.SCHEDULE else Update.REPLACED
    }

    fun takePreview(current: Boolean): String? {
        if (token != session.generation) return null
        val partial = session.pendingPartial ?: return null
        session.pendingPartial = null
        return if (current) VoiceTextFormatter.appendPartial(language, session.completed, partial) else null
    }

    fun append(hypothesis: String, punctuate: () -> Boolean): Boolean {
        if (token != session.generation) return false
        val previous = session.completed
        session.completed = decoder.accept(hypothesis, language, previous, punctuate)
        return session.completed != previous
    }

    fun finish(punctuate: (String) -> String) {
        if (token == session.generation) {
            session.completed = VoiceDraftFinalizer.finish(session.completed, start, punctuate)
        }
    }

    fun hasNewSpeech() = token == session.generation && session.hasNewSpeech(start)
}
