// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

/** Keep the last sentence together when a TTS engine imposes a UTF-16 limit. */
internal object SpeechBoundary {
    fun end(text: String, start: Int, limit: Int): Int {
        require(limit >= 2)
        val end = minOf(start + limit, text.length)
        if (end == text.length) return end
        var word = -1
        for (i in end - 1 downTo start + limit / 2) {
            if (text[i] in "。！？!?；;\n" || (text[i] == '.' && text[i + 1].isWhitespace())) {
                return i + 1
            }
            if (word == -1 && text[i].isWhitespace()) word = i + 1
        }
        return when {
            word >= 0 -> word
            text[end - 1].isHighSurrogate() -> end - 1
            else -> end
        }
    }
}
