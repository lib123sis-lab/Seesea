// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy

/** Bounds spelling probes and keeps the extra grid quota independent of the strip. */
internal class ReadingAlternatives(
    private val full: Map<String, List<CommonReadingEntry>>,
    private val short: Map<String, List<String>>,
    private val longReadings: LongReadingIndex,
    private val scores: Map<String, Int>,
) {
    class Result(
        val alternatives: List<String>,
        val repeatedKey: String?,
        val correction: String?,
        val gridOnly: List<String>,
    )

    fun search(
        code: String,
        nine: Boolean,
        policy: CorrectionPolicy,
        exact: List<String>,
        abbreviated: List<String>,
        extra: List<String>,
    ): Result {
        val correct = policy.active
        // A digit represents several letters. Keep two extra weak matches at the tail only.
        val alternativeLimit = if (nine) 7 else 5
        val alternatives = linkedSetOf<String>()
        var correction: String? = null
        val repeatedKey = if (policy.spelling && !nine && exact.isEmpty() && code.length in 5..24) {
            val candidates = linkedSetOf<String>()
            for (i in 1..code.lastIndex) {
                if (code[i] != code[i - 1]) continue
                full[code.removeRange(i, i+1)]?.firstOrNull()?.word?.let { candidates.add(it) }
            }
            candidates.singleOrNull()?.also { if (it !in abbreviated) alternatives.add(it) }
        } else null
        if (code.length in 3..24 && (exact.isEmpty() || (nine && correct && code.length >= 5))) {
            val alphabet = if (nine) '2'..'9' else 'a'..'z'
            // An exact or abbreviated hit already has a slot. Never let a second reading
            // of the same word consume the limited budget for spelling alternatives.
            fun offer(key: String) {
                if (key.length <= code.length || !key.startsWith(code)) {
                    if (policy.blockedPair(code,key)) return
                }
                full[key]?.forEach {
                    if (it.word !in exact && it.word !in abbreviated) alternatives.add(it.word)
                }
            }
            // Long abbreviations can contain one mistaken initial (including a
            // polyphonic character). Only offer an unambiguous indexed spelling.
            if (policy.near && exact.isEmpty() && abbreviated.isEmpty() && code.length in 6..16 &&
                (nine || code.count { it in "aeiouv" } <= 2)) {
                nearInitial(code, alphabet)?.let(alternatives::add)
            }
            // A unique edit of the whole reading is stronger evidence than prefix completion.
            // Probe only a bounded set of internal omissions, never the ambiguous digit keypad.
            if (!nine && policy.spelling && code.length in 5..14 && abbreviated.isEmpty()) {
                correction = spelling(code, policy, repeatedKey)
                correction?.let { alternatives.add(it) }
            }
            // One remaining letter is completion, independent of the typo preference.
            if (exact.isEmpty()) for (letter in alphabet) offer(code + letter)
            if (correct && code.length >= 4) {
                // Prefer a local transposition to arbitrary substitutions. Probe the whole
                // code in each tier before truncating, independent of the typo position.
                val probe = code.toCharArray()
                if (policy.spelling) for (i in 0 until probe.lastIndex) {
                    if (code[i] == code[i + 1]) continue
                    probe[i] = code[i + 1]
                    probe[i + 1] = code[i]
                    offer(probe.concatToString())
                    probe[i] = code[i]
                    probe[i + 1] = code[i + 1]
                }
                // A single swap in a long run has stronger evidence than a decoder
                // splice. Require a unique dictionary phrase with a frequency signal.
                if (nine && code.length in 7..16 && exact.isEmpty() && abbreviated.isEmpty() && correction == null) {
                    correction = alternatives.take(alternativeLimit).singleOrNull { word ->
                        (scores[word] ?: 0) >= 100 && (0 until code.lastIndex).any { offset ->
                            if (code[offset] == code[offset + 1]) false else {
                                val swapped = code.take(offset) + code[offset + 1] + code[offset] + code.drop(offset + 2)
                                full[swapped]?.any { it.word == word } == true
                            }
                        }
                    }
                }
                // Missing digits can spell another valid word. Reserve a bounded set
                // of distinct insertions before a crowded substitution tier fills up.
                if (policy.spelling && nine && alternatives.size < alternativeLimit) {
                    val limit = minOf(alternativeLimit, alternatives.size + 3)
                    gaps@ for (i in code.indices) {
                        val prefix = code.take(i)
                        val suffix = code.drop(i)
                        for (digit in alphabet) {
                            if (i > 0 && digit == code[i - 1]) continue
                            val bucket = full[prefix + digit + suffix] ?: continue
                            bucket.firstOrNull {
                                it.word !in exact && it.word !in abbreviated && it.word !in alternatives
                            }?.let { alternatives.add(it.word) }
                            if (alternatives.size >= limit) break@gaps
                        }
                    }
                }
                val neighbors = if (nine) DIGIT_NEIGHBORS else LETTER_NEIGHBORS
                // Transposition confidence has already been decided. A full tail can
                // no longer change, so avoid constructing discarded probe strings.
                if (policy.near) for (i in probe.indices) {
                    if (alternatives.size >= alternativeLimit) break
                    for (letter in neighbors[code[i]].orEmpty()) {
                        probe[i] = letter
                        offer(probe.concatToString())
                    }
                    probe[i] = code[i]
                }
                if (policy.spelling) for (i in code.indices) {
                    if (alternatives.size >= alternativeLimit) break
                    val prefix = code.take(i)
                    val suffix = code.substring(i + 1)
                    if (i == 0 || code[i - 1] != code[i]) offer(prefix + suffix)
                    val nearby = neighbors[code[i]].orEmpty()
                    for (letter in alphabet) {
                        if (policy.near && letter != code[i] && letter !in nearby) {
                            probe[i] = letter
                            offer(probe.concatToString())
                        }
                        if (i == 0 || letter != code[i - 1]) offer(prefix + letter + code[i] + suffix)
                    }
                    probe[i] = code[i]
                }
            }
        }
        if (policy.near && policy.spelling && code.length > 24 && exact.isEmpty() && abbreviated.isEmpty()) {
            val key = longReadings.uniqueMatch(code, if (nine) LONG_DIGIT_NEIGHBORS else LETTER_NEIGHBORS)
            if (key != null) full[key]?.forEach { alternatives.add(it.word) }
        }
        val gridOnly = overflow(code, nine, policy, exact, abbreviated, extra)
        return Result(alternatives.take(alternativeLimit), repeatedKey, correction, gridOnly)
    }

    private fun nearInitial(code: String, alphabet: CharRange): String? {
        val near = linkedSetOf<String>()
        val probe = code.toCharArray()
        for (i in probe.indices) {
            for (letter in alphabet) {
                if (letter == code[i]) continue
                probe[i] = letter
                short[probe.concatToString()]?.filterTo(near) { it.length >= 5 && it.length >= code.length - 2 }
            }
            probe[i] = code[i]
            if (near.size > 1) break
        }
        return near.singleOrNull()
    }

    fun previewInitialEdit(code: String, policy: CorrectionPolicy): String? {
        // i/u/v cannot begin a standard full syllable. A reversed onset must
        // still resolve to one complete word, with no competing adjacent swap.
        val word = if (code[0] in "iuv" && code[1] !in "aeiouv") {
            val corrected = code[1].toString() + code[0] + code.substring(2)
            full[corrected]?.singleOrNull()?.word?.takeIf { it.length >= 2 }
        } else extraInitial(code)
        if (word == null) return null
        // Repetitions have their own precedence in the settled page. Also reject
        // conflicts with omissions and transpositions without enumerating neighbours.
        if ((1..code.lastIndex).any { code[it] == code[it - 1] && code.removeRange(it, it + 1) in full })
            return null
        return word.takeIf { spelling(code, policy, null) == it }
    }

    private fun extraInitial(code: String): String? {
        if (code.length !in 6..14 || code[0] in "aeiouv" || code[1] in "aeiouv" ||
            (code[0] in "zcs" && code[1] == 'h')) return null
        return full[code.drop(1)]?.singleOrNull()?.word?.takeIf { it.length >= 3 }
    }

    private fun spelling(code: String, policy: CorrectionPolicy, repeatedKey: String?): String? {
        val hits = linkedSetOf<String>()
        fun probeFull(candidate: String) {
            if (policy.blockedPair(code,candidate)) return
            full[candidate]?.firstOrNull()?.word?.let { hits.add(it) }
        }
        for (i in 0 until code.lastIndex) {
            if (code[i] != code[i + 1]) {
                probeFull(code.take(i) + code[i+1] + code[i] + code.drop(i+2))
            }
        }
        if (hits.isEmpty()) {
            for (i in 1 until code.length) {
                val left = code.take(i)
                val right = code.drop(i)
                for (letter in "aeiouvngh") probeFull(left + letter + right)
                if (hits.size > 1) break
            }
        }
        // An extra initial before a whole phrase or a stray nasal coda
        // used to wait behind an already full correction quota. Admit only
        // unambiguous dictionary readings, keeping explicit fuzzy choices.
        if (hits.isEmpty() && repeatedKey == null && code.length >= 6) {
            extraInitial(code)?.let(hits::add)
            for (i in 2 until code.lastIndex) {
                if (code[i] != 'g' || code[i - 1] != 'n' || code[i + 1] in "aeiouv") continue
                val shorter = code.removeRange(i, i + 1)
                if (!policy.blockedPair(code, shorter)) {
                    full[shorter]?.singleOrNull()?.word?.let(hits::add)
                }
            }
        }
        return repeatedKey ?: hits.singleOrNull()
    }

    private fun overflow(
        code: String,
        nine: Boolean,
        policy: CorrectionPolicy,
        exact: List<String>,
        abbreviated: List<String>,
        extra: List<String>,
    ): List<String> {
        return if (nine && policy.near && policy.spelling && code.length in 5..8) {
            NumericOverflow.collect(code, extra.drop(4), exact + abbreviated,
                DIGIT_NEIGHBORS) { key, emit -> full[key]?.take(4)?.forEach { emit(it.word) } }
        } else if (!nine && policy.spelling && exact.isNotEmpty() && code.length in 5..10) {
            // Preserve the exact reading. A missing onset or nasal coda can also
            // form another valid query. Reserve only secondary, attested readings.
            val tail = ArrayList<String>(4)
            for (at in 1 until code.length) {
                if (code[at] !in "aeiouv" && code[at - 1] !in "aeiouv") continue
                val left = code.take(at)
                val right = code.drop(at)
                for (letter in "nghbpmfdltzcsjqxrwky") {
                    if (letter == code[at - 1]) continue
                    if (policy.blockedPair(code,left + letter + right)) continue
                    val word = full[left + letter + right]?.firstOrNull()?.word ?: continue
                    if (word !in exact && word !in abbreviated && word !in tail) tail.add(word)
                }
            }
            tail.sortedByDescending { scores[it] ?: 0 }.take(4)
        } else extra.drop(4)
    }

    private companion object {
        private fun neighbors(vararg rows: String): Map<Char, String> = buildMap {
            for (row in rows) for (i in row.indices) {
                put(row[i], buildString {
                    if (i > 0) append(row[i - 1])
                    if (i < row.lastIndex) append(row[i + 1])
                })
            }
        }
        private val DIGIT_NEIGHBORS = neighbors("23", "456", "789").mapValues { (digit, horizontal) ->
            // Preserve horizontal order, then the keys directly above and below.
            buildString {
                append(horizontal)
                if (digit >= '5') append(digit - 3)
                if (digit <= '6') append(digit + 3)
            }
        }
        // At 25+ digits allow a single wrong key anywhere, only when unique.
        private val LONG_DIGIT_NEIGHBORS = DIGIT_NEIGHBORS.mapValues { "23456789" }
        private val LETTER_NEIGHBORS = neighbors("qwertyuiop", "asdfghjkl", "zxcvbnm")
    }
}
