/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

/** Main-thread recorder callbacks. A final result may queue a commit behind native input work. */
@androidx.annotation.Keep // Signed instrumentation must call the same commit gate after R8.
internal class VoiceDictationSession {
    companion object {
        fun stablePrefix(previous: CharSequence, next: String): Int {
            var same = 0
            while (same < previous.length && same < next.length && previous[same] == next[same]) same++
            return if (same > 0 && previous[same - 1].isHighSurrogate()) same - 1 else same
        }
    }

    @Volatile var generation = 0L
        private set
    private var committing = false
    private var delivered: Long? = null
    var completed = ""
    var pendingPartial: String? = null

    fun hasNewSpeech(start: Int) = completed.drop(start).isNotBlank()

    fun invalidate() {
        generation++
        pendingPartial = null
    }

    fun discard() {
        invalidate()
        completed = ""
    }

    /** A terminal callback still needs to reset the UI after an editor change. */
    fun listen(current: () -> Boolean, delegate: VoiceRecognitionListener): VoiceRecognitionListener {
        val token = generation
        return object : VoiceRecognitionListener {
            private var ended = false
            private fun open() = token == generation && !ended
            private fun end(block: () -> Unit) {
                if (!open()) return
                ended = true
                block()
            }

            override fun onPartialResult(hypothesis: String?) {
                if (open() && current()) delegate.onPartialResult(hypothesis)
            }
            override fun onResult(hypothesis: String?) {
                if (open() && current()) delegate.onResult(hypothesis)
            }
            override fun onFinalResult(hypothesis: String?) = end { delegate.onFinalResult(hypothesis) }
            override fun onError(exception: Exception?) = end { delegate.onError(exception) }
            override fun onTimeout() = end { delegate.onTimeout() }
        }
    }

    /** Recheck on the main thread immediately before handing the captured draft to the editor. */
    fun commit(token: Long, current: Boolean, recording: Boolean, text: String, insert: (String) -> Unit): Boolean {
        if (committing || delivered == token || token != generation || !current || recording || text.isBlank()) return false
        committing = true
        try {
            insert(text)
            delivered = token
            if (token == generation) {
                completed = ""
                pendingPartial = null
            }
            return true
        } finally {
            committing = false
        }
    }
}
