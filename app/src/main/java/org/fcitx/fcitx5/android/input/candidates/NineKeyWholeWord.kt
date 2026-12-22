// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

/** Break ties in favor of known everyday spellings only after the normal quality gates.
 * Never introduce a filtered/forgotten word, or let dictionary file order override learning.
 */
internal object NineKeyWholeWord {
    /** A digit collision cannot displace the regular leader. A user selecting
     * the actual initials explicitly resolves that ambiguity. */
    fun reserveInitials(words: List<String>, word: String, selected: Boolean): List<String> {
        val position = if (selected || words.isEmpty()) 0 else 1
        val old = words.indexOf(word)
        if (old in 0..position) return words
        val out = words.toMutableList()
        if (old >= 0) out.removeAt(old)
        out.add(position, word)
        return out
    }

    fun promote(
        candidates: List<String>,
        exact: Collection<String>
    ): List<String> {
        if (candidates.size < 2 || exact.isEmpty()) return candidates
        val index = candidates.indexOfFirst { it in exact }
        if (index <= 0) return candidates
        return candidates.toMutableList().apply { add(0, removeAt(index)) }
    }

    /** Whole readings beat partial chips. Do not consume a different digit span on tap. */
    fun merge(whole: String?, leading: List<String>, rest: List<String>): List<String> {
        if (leading.isEmpty()) return rest
        val result = LinkedHashSet<String>(leading.size + rest.size)
        if (whole != null && whole in rest) result.add(whole)
        result.addAll(leading)
        result.addAll(rest)
        return ArrayList(result)
    }

    /** The global word index stores one pronunciation. A polyphone may have others in
     * the active digit bucket. Prefer only rows compatible with the explicit selection. */
    fun matchingReadings(
        bucket: List<Pair<String, String>>,
        syllables: List<String>?,
        filter: String?
    ): Map<String, String> {
        if (syllables == null && filter == null) return emptyMap()
        val matches = mutableMapOf<String, String>()
        for ((word, reading) in bucket) {
            val accepted = if (syllables != null) {
                NineKeyInitialsFilter.matchesSegmentation(reading, syllables)
            } else {
                NineKeyInitialsFilter.matches(reading, filter.orEmpty())
            }
            if (accepted) matches[word] = reading
        }
        return matches
    }
}
