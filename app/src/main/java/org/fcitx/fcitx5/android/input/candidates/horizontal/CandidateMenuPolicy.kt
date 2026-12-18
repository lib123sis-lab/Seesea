/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.horizontal

internal object CandidateMenuPolicy {
    fun reactsToLongPress(text: String, passwordField: Boolean = false, specialEntry: Boolean = false) =
        !passwordField && !specialEntry && text.isNotBlank() && text.none(Char::isISOControl) &&
            text.any { it.category != CharCategory.FORMAT && it != '\uFE0F' && it != '\uFE0E' }

    // Never reuse an unrelated native prefix ticket for a pinned dropdown-only word.
    fun promote(texts: Array<String>, tickets: IntArray, word: String, fallback: Int): Pair<Array<String>, IntArray> {
        val old = texts.indexOf(word)
        val id = if (old >= 0) tickets[old] else fallback
        val rest = texts.indices.filter { texts[it] != word }
        return (arrayOf(word) + rest.map { texts[it] }) to (intArrayOf(id) + rest.map { tickets[it] })
    }
}
