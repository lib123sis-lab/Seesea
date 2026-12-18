// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/** Keep English word boundaries when a recognizer emits segmented Chinese text. */
internal object VoiceTextFormatter {
    private fun asciiWord(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'
    private fun han(c: Char) = c in '\u4e00'..'\u9fff'

    /** Full-width ASCII (ＣＮ) and the ideographic space are common in Chinese decodes. */
    private fun halfWidth(c: Char): Char = when (c) {
        in '\uFF01'..'\uFF5E' -> (c.code - 0xFEE0).toChar()
        '\u3000' -> ' '
        else -> c
    }

    /** Zero-width and bidi marks carry no text and interfere with term matching. */
    private fun invisible(c: Char) =
        c == '\uFEFF' || c in '\u200B'..'\u200F' || c in '\u202A'..'\u202E'

    private fun needsSpace(left: CharSequence, right: CharSequence, rightStart: Int = 0): Boolean {
        if (left.isEmpty() || rightStart >= right.length) return false
        val before = left.last()
        val after = right[rightStart]
        if (!asciiWord(after) && after !in "([{\"'") return false
        if (before == '.' && left.length > 1 && left[left.lastIndex - 1].isDigit() && after.isDigit()) return false
        return (asciiWord(before) && (asciiWord(after) || after in "([{\"'")) ||
            (before in ",.!?;:)]}\"'" && asciiWord(after))
    }

    fun normalized(language: String, text: String): String {
        if (language == "en") return text
        val output = StringBuilder(text.length)
        var pendingSpace = false
        for (raw in text) {
            if (invisible(raw)) continue
            val current = halfWidth(raw)
            if (current.isWhitespace()) {
                if (output.isNotEmpty()) pendingSpace = true
                continue
            }
            if (pendingSpace) {
                // Chinese text must stay compact: the segmenter inserts spaces between every
                // character, which would otherwise survive into the committed text.
                // Keep an existing separator between Arabic and Chinese numerals so normalizing
                // the latter cannot join two previously separate numbers. 点 remains compact for
                // ordinary clock forms such as "12 点 半".
                val previous = output.last()
                val numericBoundary = (previous.isDigit() && current != '点' && VoiceNumberNormalizer.isNumeral(current)) ||
                    (current.isDigit() && previous != '点' && VoiceNumberNormalizer.isNumeral(previous))
                if (numericBoundary || (!han(previous) && !han(current) && needsSpace(output, current.toString()))) {
                    output.append(' ')
                }
                pendingSpace = false
            }
            output.append(current)
        }
        return output.toString()
    }

    /** A decoder endpoint, never the cadence of partial updates, indicates a pause.
     * Avoid splitting short names, numbers, explicit punctuation and unfinished phrases.
     */
    fun pauseAfter(segment: String, next: String): String {
        if (segment.length < 4 || !han(segment.last()) || next.isEmpty() || !han(next.first())) return ""
        if (VoiceRulePunctuator.hasSpokenCommands(segment + next)) return ""
        return when {
            segment.endsWith("吗") || segment.endsWith("呢") -> "？"
            segment.endsWith("了") || segment.endsWith("吧") || segment.endsWith("好的") -> "，"
            next.startsWith("然后") || next.startsWith("但是") || next.startsWith("接下来") -> "，"
            else -> ""
        }
    }

    private fun join(completed: String, next: String): String {
        if (next.isEmpty()) return completed
        return if (completed.lastOrNull()?.isWhitespace() != true && needsSpace(completed, next))
            "$completed $next" else completed + next
    }

    fun appendFinal(language: String, completed: String, text: String): String {
        if (text.isBlank()) return completed
        if (language == "en") return completed + text + " "
        val normalizedText = normalized(language, text)
        val finalText = if (language == "cn") VoiceNumberNormalizer.normalize(normalizedText) else normalizedText
        return join(completed, finalText)
    }

    fun appendPartial(language: String, completed: String, text: String): String =
        if (language == "en") completed + text else join(completed, normalized(language, text))
}
