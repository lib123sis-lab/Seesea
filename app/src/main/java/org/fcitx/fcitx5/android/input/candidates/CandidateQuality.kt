// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.lm.WordBigramProvider

/** Inspect only the leading window. Use source positions throughout, including duplicate texts. */
internal object CandidateQuality {
    private const val LIMIT = 24

    private fun unfinished(text: String): Boolean = text.length == 2 &&
        text[0] in "我你他她它咱您谁" && text[1] in "既及虽若将把被与和对却而但"

    // A matching pair inside 西安 says nothing about the join immediately before it.
    fun supported(word: String): Boolean {
        if (word.length !in 4..12) return false
        val mid = word.length / 2
        if (word.length % 2 == 0 && word.regionMatches(0, word, mid, mid)) return true
        val model = WordBigramProvider.get()?.takeIf { it.isLoaded } ?: return false
        return (2..minOf(4, word.length - 2)).any { i ->
            model.bigram(word.substring(0, i), word.substring(i)) < 0f
        }
    }

    /** Four syllables have a single 2+2 split. Avoid giving the whole Cartesian
     * product of two homophone lists the same weight as an attested reading.
     * This only prunes synthetic copies, never native, exact or learned entries. */
    fun joins(pairs: List<String>, whole: Collection<String>, endings: Collection<String>,
              evidence: (String) -> Boolean = ::supported): List<String> {
        if (pairs.isEmpty()) return pairs
        val competing = whole.any { it.length in 2..4 }
        val preferred = if (competing || endings.isEmpty()) null else
            pairs.firstOrNull { it.length == 4 && it.substring(2) in endings }
        if (!competing && preferred == null) return pairs
        return pairs.filter { it == preferred || it in whole || evidence(it) }
    }

    /** Null means identity. Never remove a native, learned or explicitly selected ticket.
     * Only discard unsupported generated fragments with a conflicting syllable split.
     * Other uncertain guesses remain selectable behind the useful prefixes. */
    fun order(words: List<String>, exact: Collection<String>, generated: (Int) -> Boolean,
              native: (Int) -> Boolean, protected: (Int) -> Boolean,
              evidence: (String) -> Boolean = ::supported): IntArray? {
        val head = words.firstOrNull() ?: return null
        if (words.size < 2 || head.length !in 3..12 || head !in exact) return null
        val end = minOf(words.size, LIMIT)
        var weak: BooleanArray? = null
        var omit: BooleanArray? = null
        for (i in 1 until end) {
            val word = words[i]
            if (word.length !in 2..12 || word in exact || head.startsWith(word)) continue
            val assembly = generated(i)
            val fragment = unfinished(word.take(2))
            val suspect = assembly && word.length >= head.length ||
                native(i) && (unfinished(word) || word.length > head.length && fragment)
            if (!suspect || protected(i) || evidence(word)) continue
            if (weak == null) weak = BooleanArray(end)
            weak[i] = true
            if (assembly && fragment && word.length > head.length) {
                if (omit == null) omit = BooleanArray(end)
                omit[i] = true
            }
        }
        if (weak == null) return null
        val result = IntArray(words.size)
        var n = 0
        for (i in 0 until end) if (!weak[i]) result[n++] = i
        for (i in 1 until end) if (weak[i] && omit?.get(i) != true) result[n++] = i
        for (i in end until words.size) result[n++] = i
        return if (n == words.size) result else result.copyOf(n)
    }
}
