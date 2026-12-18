// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/** Map recognizer tokens to UTF-16 indices, rejecting incomplete timing. */
internal object VoiceTokenClock {
    // Sherpa may insert punctuation or separators into the displayed string only.
    // Require every non-separator to align exactly. Never guess which syllable was omitted.
    fun align(text: String, tokens: Array<String>, times: FloatArray): FloatArray? {
        if (times.size < 2 || times.size != tokens.size || times.size > 2 * text.length + 1 ||
            times.last() <= times.first() || times.indices.any {
                !times[it].isFinite() || times[it] < 0f || (it > 0 && times[it] < times[it - 1])
            }) return null
        val mapped = FloatArray(text.length)
        var at = 0
        for (j in tokens.indices) {
            // A standalone SentencePiece boundary carries no sound. Keep the real
            // token timestamps on either side, so a pause still protects repetition.
            if (tokens[j] == "▁") continue
            val token = tokens[j].removePrefix("▁")
            // Only Latin pieces can share a timestamp. A grouped Chinese token
            // cannot tell us the interval between its characters.
            if (token.isEmpty() || (token.length > 1 && token.any { it.code !in 32..126 })) return null
            while (at < text.length && !text.startsWith(token, at)) {
                if (!separator(text[at++])) return null
            }
            if (at == text.length) return null
            mapped.fill(times[j], at, at + token.length)
            at += token.length
        }
        while (at < text.length) if (!separator(text[at++])) return null
        return mapped
    }

    private fun separator(c: Char) = c.isWhitespace() || c in "，。！？,.!?、：:；;"
}
