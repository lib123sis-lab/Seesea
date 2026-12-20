// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

/** Captures one immutable reading for both the bar and its paging generation. */
internal class ReadingBoundary(
    private val completion: String?,
    private val syllables: List<String>,
    private val chars: (String) -> Collection<String>?,
    private val protected: Set<String>
) {
    fun conflicts(word: String): Boolean {
        if (word.length !in 2..12 || word in protected || word.any { it !in '㐀'..'鿿' }) return false
        if (completion != null && word.length == completion.length + 1 &&
            word.startsWith(completion) && word.last() in "而二儿尔呃额啊哦哟的了呢吗呀吧") return true
        if (syllables.size < 3 || word.length > syllables.size) return false
        // Only reject a confirmed n/l substitution. Never infer an error from
        // missing data, a polyphone or a bare initial.
        for (i in 0 until word.length) {
            val reading = syllables[i]
            if (reading.length < 2 || reading.first() !in "nl") continue
            val expected = chars(reading)
            val ch = word[i].toString()
            if (expected.isNullOrEmpty() || ch in expected) continue
            val other = (if (reading.first() == 'n') "l" else "n") + reading.drop(1)
            if (chars(other)?.contains(ch) == true) return true
        }
        return false
    }
}
