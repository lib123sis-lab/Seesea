// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/** One recording. Never punctuate an earlier recording or append partial previews. */
internal class VoiceSegments(private var segmentStart: Int) {
    fun append(language: String, completed: String, next: String, punctuate: () -> Boolean): String {
        if (next.isBlank()) return completed
        val mark = if (language == "cn" && completed.length > segmentStart && punctuate()) {
            VoiceTextFormatter.pauseAfter(completed.substring(segmentStart), next.trimStart())
        } else ""
        val result = VoiceTextFormatter.appendFinal(language, completed + mark, next)
        segmentStart = completed.length + mark.length
        return result
    }
}
