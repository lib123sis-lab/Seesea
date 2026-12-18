// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

/** One confirmed whole candidate, usable only by the immediately following backspace tap. */
internal class PinyinRecovery(
    val word: String, val code: String, val start: Int, val text: String,
    val connection: Any, val session: Long, val movement: Long, val epoch: Long, val at: Long
) {
    val end = start + word.length
    private var down = false
    private var up = false

    fun gesture(dispatched: Long) {
        when {
            !down && dispatched == epoch + 1 -> down = true
            down && dispatched == epoch + 2 -> up = true
        }
    }

    fun owns(ic: Any?, owner: Long, edit: Long, dispatched: Long, now: Long): Boolean =
        down && up && dispatched == epoch + 3 && owner == session && ic === connection &&
            edit == movement && now - at in 0L..WINDOW_MS

    fun matches(value: CharSequence?, left: Int, right: Int, selected: Boolean): Boolean =
        left == (if (selected) start else end) && right == end && value != null &&
            text.contentEquals(value) && text.regionMatches(start, word, 0, word.length)

    companion object {
        const val WINDOW_MS = 900L
        fun eligible(word: String, code: String): Boolean =
            word.length in 2..12 && word.all { it in '\u4e00'..'\u9fff' } &&
                code.length in word.length..48 && code.all { it in 'a'..'z' }
    }
}
