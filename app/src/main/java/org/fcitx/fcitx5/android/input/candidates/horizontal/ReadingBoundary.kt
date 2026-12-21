// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

/** Captures one immutable reading for both the bar and its paging generation. */
internal class ReadingBoundary(
    private val completion: String?,
    private val syllables: List<String>,
    private val chars: (String) -> Collection<String>?,
    private val protected: Set<String>,
    private val weakStem: String? = null,
    private val exactHead: String? = null,
    private val indexed: (String) -> Boolean = { false }
) {
    // When two completions agree on a stem, a bare adjective glued to
    // their third syllable should not displace either. Keep all native tickets.
    companion object {
        // Only shift a literal ticket behind a unique mixed completion. One or two
        // changed characters or a known ending is too little evidence for a swap.
        fun weakMixedLead(word: String, completion: String, known: (String) -> Boolean,
                          linked: (String) -> Boolean, previous: String? = null,
                          chars: (String) -> Collection<String>? = { null }): Boolean {
            if (word.length !in 4..8 || word.length != completion.length ||
                word.last() == completion.last() || word.any { it !in '㐀'..'鿿' }) return false
            var changes = 0
            for (i in 0 until word.lastIndex) if (word[i] != completion[i]) changes++
            if (changes < 3 || known(word) || linked(word)) return false
            if (!known(word.takeLast(2))) return true
            // A known pair need not match this spelling. Keep the literal ticket
            // when data is missing, or either reading is plausible.
            if (previous == null || previous.length < 3) return false
            val expected = chars(previous) ?: return false
            val i = word.lastIndex - 1
            return completion[i].toString() in expected && word[i].toString() !in expected
        }

        // Both ends are anchored to actual keys. Check only fully typed
        // syllables, with positive evidence for the dictionary character.
        fun mismatchedMixedEdge(code: String, word: String, target: String, reading: String,
                                chars: (String) -> Collection<String>?): Boolean {
            if (word.length != target.length || word.length !in 4..8 || word == target ||
                word.any { it !in '㐀'..'鿿' } || target.any { it !in '㐀'..'鿿' }) return false
            fun mismatch(index: Int, syllable: String): Boolean {
                if (word[index] == target[index] || syllable.length < 3) return false
                val choices = chars(syllable) ?: return false
                return target[index].toString() in choices && word[index].toString() !in choices
            }
            val first = reading.substringBefore(' ')
            val last = reading.substringAfterLast(' ')
            return (code.startsWith(first) && mismatch(0, first)) ||
                (code.endsWith(last) && mismatch(word.lastIndex, last))
        }

        // Restrict mixed shortcuts to two explicit initials plus a full suffix.
        // An arbitrary letter inside a syllable is never an initial.
        fun initialConflict(code: String, target: String, word: String, mixed: String? = null,
                            conflicts: (Char, Char, Char) -> Boolean): Boolean {
            if (word.length != target.length || target.length !in 3..8 || target == word ||
                ('n' !in code && 'l' !in code) || word.any { it !in '㐀'..'鿿' }) return false
            val count = if (mixed == null) {
                if (code.length != target.length) return false
                target.length
            } else {
                val parts = mixed.split(' ')
                if (parts.size != target.length || code != parts[0].take(1) + parts[1].take(1) +
                    parts.drop(2).joinToString("")) return false
                2
            }
            return (0 until count).any { conflicts(code[it], target[it], word[it]) }
        }

        fun weakLead(word: String, endings: List<String>, adjective: (String) -> Boolean,
                     known: (String) -> Boolean): Boolean =
            word.length == 3 && endings.size == 2 && word.all { it in '㐀'..'鿿' } &&
                endings.all { it.length == 4 && !it.startsWith(word.take(2)) } &&
                endings.any { it[2] == word[2] } && adjective(word.take(2)) && !known(word)
    }

    // A unique completion can lead one key before the nasal ending arrives.
    // Defer literal guesses for that shorter spelling, without dropping tickets.
    fun shortenedEnding(word: String, code: String): Boolean {
        val target = completion ?: return false
        if (target.length !in 4..10 || syllables.size != target.length ||
            word.length !in target.length..target.length + 1 || word in protected ||
            word.any { it !in '㐀'..'鿿' }) return false
        val last = syllables.last()
        if (last.length < 3 || last.last() !in "ng" ||
            syllables.joinToString("") != code + last.last()) return false
        val current = chars(last) ?: return false
        if (target.takeLast(1) !in current || word.takeLast(1) in current) return false
        val tail = last.dropLast(1)
        val literal = if (word.length == target.length) {
            word.takeLast(1) in chars(tail).orEmpty()
        } else {
            (1 until tail.length).any { split ->
                word[word.lastIndex - 1].toString() in chars(tail.take(split)).orEmpty() &&
                    word.takeLast(1) in chars(tail.drop(split)).orEmpty()
            }
        }
        if (!literal || indexed(word)) return false
        // A dictionary pair may still strand a preposition at the end of
        // a sentence. Require the same stem and no attested longer ending.
        return !indexed(word.takeLast(2)) || (target.length >= 5 && word.length == target.length &&
            word.last() in "把被将给向从对为" && word.regionMatches(0, target, 0, target.length - 1) &&
            !indexed(word.takeLast(3)))
    }

    fun redundantTail(word: String): Boolean =
        completion != null && word.length == completion.length + 1 &&
            word.startsWith(completion) && word.last() in "而二儿尔呃额啊哦哟的了呢吗呀吧"

    fun conflicts(word: String): Boolean {
        if (word.length !in 2..12 || word in protected || word.any { it !in '㐀'..'鿿' }) return false
        // A family of unsupported adjective + one-character guesses must not
        // refill the slot just vacated by the same splice under a different tone.
        if (weakStem != null && word.length == 3 && word.startsWith(weakStem) &&
            !indexed(word) && !indexed(word.takeLast(2))) return true
        // Both the complete expression and its final pair have indexed readings.
        // Keep dictionary homophones, repeated pairs and attested word transitions.
        if (exactHead != null && word.length == 4 && word.startsWith(exactHead.take(2)) &&
            word[2] != exactHead[2] && word[3] != exactHead[3] && word[2] != word[3] &&
            !indexed(word) && !indexed(word.takeLast(2)) &&
            !org.fcitx.fcitx5.android.input.candidates.CandidateQuality.supported(word)) return true
        if (redundantTail(word)) return true
        // A word starting with a split of the first syllable can shift the
        // remaining characters. Never hide a protected lead or a real compound.
        if (completion?.length == 4 && syllables.size == 4 && word.length == 4 &&
            word[2] != completion[2] && word[3] != completion[3] &&
            syllables[0].length >= 4 && syllables[1].length > 1 && syllables[2].length > 1 &&
            word.take(2) != completion.take(2) &&
            word[2].toString() in chars(syllables[1]).orEmpty() &&
            word[3].toString() in chars(syllables[2]).orEmpty() &&
            word[1].toString() !in chars(syllables[1]).orEmpty() &&
            !org.fcitx.fcitx5.android.data.ranking.JiebaPos.current.has(word) &&
            !org.fcitx.fcitx5.android.input.candidates.CandidateQuality.supported(word)) return true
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
