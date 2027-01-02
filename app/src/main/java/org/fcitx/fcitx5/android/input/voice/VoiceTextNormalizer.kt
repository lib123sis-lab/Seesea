/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

/**
 * Cleans up offline recognizer output before it is shown or committed.
 *
 * Streaming recognizers emit one token per word, so Chinese transcripts arrive as `时 间 照 我` and end up with
 * visible gaps both in the inline row and in the editor. Spaces inside a run of Han characters are
 * dropped; a space that separates Han from Latin/digits (or that has no Han neighbour) is kept,
 * because `用 Vosk 识别` and ordinary ASCII text must not be glued together.
 */
object VoiceTextNormalizer {

    private val joinedPunctuation = setOf(
        '，', '。', '！', '？', '、', '；', '：', '“', '”', '‘', '’', '（', '）', '《', '》', '…', '—',
        '·', '「', '」', '【', '】',
    )

    private val han = Regex("""\p{sc=Han}""")

    private fun joins(c: Char): Boolean =
        c in '\u4e00'..'\u9fa5' || c in joinedPunctuation || han.matches(c.toString())

    fun compactChinese(text: String): String {
        if (text.isEmpty()) return text
        val out = StringBuilder(text.length)
        var index = 0
        while (index < text.length) {
            val c = text[index]
            if (!c.isWhitespace()) {
                out.append(c)
                index++
                continue
            }
            var next = index + 1
            while (next < text.length && text[next].isWhitespace()) next++
            val previous = out.lastOrNull()
            val following = text.getOrNull(next)
            val drop = previous != null && following != null && joins(previous) && joins(following)
            if (!drop) out.append(' ')
            index = next
        }
        return out.toString().trim()
    }
}
