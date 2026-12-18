package org.fcitx.fcitx5.android.input.voice

/** Applies final punctuation to the current recording only, keeping earlier drafts untouched. */
internal object VoiceDraftFinalizer {
    fun finish(completed: String, start: Int, punctuate: (String) -> String): String {
        if (completed.isBlank()) return completed
        val from = start.coerceIn(0, completed.length)
        val head = completed.substring(0, from)
        val tail = completed.substring(from)
        if (tail.isBlank()) return completed
        val trimmed = tail.trimStart()
        val separator = tail.substring(0, tail.length - trimmed.length)
        return head + separator + punctuate(trimmed)
    }
}
