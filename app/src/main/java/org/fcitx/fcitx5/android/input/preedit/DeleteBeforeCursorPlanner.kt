/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.preedit

/**
 * P0-2: turns a `BreakIterator.preceding()` boundary into a safe delete count.
 *
 * `BreakIterator.preceding(length)` returns `BreakIterator.DONE` (-1) when it cannot find a
 * boundary before the end of the text. That happens for empty runs, for some emoji-only and
 * punctuation-only inputs, and on ICU versions that disagree with the text sent to them. The old
 * `(length - boundary).coerceIn(1, 64)` mapped that -1 to 64 (or 128 for sentences), so a single
 * graded backspace deleted the whole field - the "26-key rapid tap wipes the sentence" report.
 *
 * Degrade to one character instead, and never propose more than actually sits behind the cursor.
 * Counts are in code points because `deleteSurroundingTextInCodePoints` is what the service uses
 * on API 24+; a UTF-16 length would cut surrogate pairs in half.
 */
internal object DeleteBeforeCursorPlanner {

    const val WORD_WINDOW_CHARS = 64

    const val SENTENCE_WINDOW_CHARS = 128

    fun wordDeleteCount(text: String, boundary: Int): Int =
        resolve(text, boundary, WORD_WINDOW_CHARS)

    fun sentenceDeleteCount(text: String, boundary: Int): Int =
        resolve(text, boundary, SENTENCE_WINDOW_CHARS)

    /**
     * @return code points to delete, always in `1..min(maxCodePoints, codePoints(text))`, or 0 when
     * there is nothing behind the cursor.
     */
    fun resolve(text: String, boundary: Int, maxCodePoints: Int): Int {
        if (text.isEmpty() || maxCodePoints <= 0) return 0
        val available = text.codePointCount(0, text.length)
        if (available == 0) return 0
        val proposed = if (boundary < 0 || boundary > text.length) {
            // BreakIterator.DONE (or an out-of-range boundary): never take the whole window.
            1
        } else {
            text.codePointCount(boundary, text.length).coerceAtLeast(1)
        }
        return proposed.coerceIn(1, minOf(maxCodePoints, available))
    }

    fun codePointCount(text: String): Int = text.codePointCount(0, text.length)
}
