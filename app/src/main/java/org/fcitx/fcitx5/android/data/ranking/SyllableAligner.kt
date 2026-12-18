/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.ranking

import org.fcitx.fcitx5.android.data.pinyin.HandwritingPinyin

/**
 * Cheap syllable alignment check between the typed Pinyin run and a candidate word.
 *
 * The 26-key engine hands the keyboard a plain Pinyin run (`hangzhou`) plus a ranked list that
 * may contain words which only cover a prefix of it (`含` = `hàn`) or an unrelated reading. This
 * object answers one question per candidate: does the candidate's **own** reading cover the whole
 * run, syllable by syllable?
 *
 * Rules requested for item B:
 *  * the concatenated candidate readings must be **exactly as long** as the typed run, so a word
 *    covering only the first syllable is rejected;
 *  * initials must agree (the usual fuzzy pairs `zh/z`, `ch/c`, `sh/s`, `n/l`, `f/h`, `r/l` are
 *    accepted because the engine already treats them as equal);
 *  * finals may be fuzzy (`an/ang`, `en/eng`, `in/ing`, `ian/iang`, `uan/uang`, `ü/u/v`) but a
 *    whole final may not be missing;
 *  * a candidate that the table has no reading for is reported separately, so callers can choose
 *    to drop it instead of ranking it low.
 *
 * Fuzzy typing changes the length of the run (`hanzhou` is one letter shorter than `hangzhou`),
 * so every reading is expanded into the spellings a user may legitimately type — `hang`/`han`,
 * `zhou`/`zou`, `zhuang`/`zuang`/`zhuan` — and the DP walks those spellings instead of the raw
 * syllables.
 *
 * Learned fuzzy preferences (九键「学习式模糊音」) hook in through the optional [fuzzyWeight]
 * parameter: coverage stays the same, but a match that only works through a fuzzy pair keeps a
 * small penalty until the user's own typing shows that they like that pair. The weight can only
 * shrink that penalty — it never turns a non-match into a match.
 *
 * Everything here is a pure function over an injectable [ReadingSource]; the shipping source reads
 * the handwriting Pinyin table, tests inject a tiny map and never touch the asset.
 */
object SyllableAligner {

    /** The candidate reading covers the typed run exactly. */
    const val ALIGNED = 0.0

    /** The table has no reading for at least one character of the candidate. */
    const val UNKNOWN_READING = -1.0

    /** The reading is known but does not cover the typed run. */
    const val MISALIGNED = -2.0

    /**
     * Largest penalty a fully unlearned fuzzy match may carry. Learned weights pull it towards
     * [ALIGNED], so a pair the user keeps typing becomes indistinguishable from an exact match,
     * while an unseen pair stays slightly behind one.
     */
    const val FUZZY_PENALTY = 0.25

    /** Toneless readings of a single character, or null when the table has none. */
    fun interface ReadingSource {
        fun readingsOf(char: Char): List<String>?
    }

    /** The shipping reading source: the handwriting Pinyin table, tone marks stripped below. */
    val HANDWRITING: ReadingSource = ReadingSource { char ->
        HandwritingPinyin.readingsOf(char).ifEmpty { null }
    }

    /** Matched syllables plus the penalty, returned by [align]. */
    data class Alignment(
        val penalty: Double,
        val syllables: List<String>,
        /** Fuzzy pairs the winning path had to use; empty for an exact reading. */
        val fuzzyPairs: List<FuzzyPair> = emptyList(),
    ) {
        /** True whenever the readings cover the run, even if only through a fuzzy pair. */
        val isAligned: Boolean get() = penalty > UNKNOWN_READING
    }

    /**
     * Item B: `0.0` when [word] reads exactly like [input], `-2.0` when the readings do not cover
     * it, `-1.0` when the table has no reading for one of the characters.
     */
    fun alignmentPenalty(input: String, word: String): Double =
        alignmentPenalty(input, word, HANDWRITING)

    /** Testable overload with an explicit reading table. */
    fun alignmentPenalty(input: String, word: String, source: ReadingSource): Double =
        align(input, word, source).penalty

    /**
     * Learned-fuzzy overload: [fuzzyWeight] maps a [FuzzyPair.key] to a `0..1` preference. A match
     * that needs a fuzzy pair is scored `-FUZZY_PENALTY * (1 - weight)`, i.e. an unseen pair keeps a
     * small penalty and a learned one is as good as exact. A `null` provider keeps the old
     * behaviour (fuzzy pairs are free of charge).
     */
    fun alignmentPenalty(
        input: String,
        word: String,
        fuzzyWeight: ((String) -> Double)?,
    ): Double = alignmentPenalty(input, word, HANDWRITING, fuzzyWeight)

    /** Full overload with both an explicit reading table and a learned-fuzzy provider. */
    fun alignmentPenalty(
        input: String,
        word: String,
        source: ReadingSource,
        fuzzyWeight: ((String) -> Double)?,
    ): Double = align(input, word, source, fuzzyWeight).penalty

    /** Initials are a ranking hint only. They must never validate a full spelling or teach a fuzzy pair. */
    internal fun rankingPenalty(
        input: String, word: String, source: ReadingSource = HANDWRITING,
        fuzzyWeight: ((String) -> Double)? = null,
    ): Double {
        val typed = normalizeInput(input)
        if (typed != null && typed.length == word.length && word.length >= 2) {
            var full = true
            for ((index, ch) in word.withIndex()) {
                val readings = source.readingsOf(ch) ?: return UNKNOWN_READING
                var initial = false
                var exact = false
                for (reading in readings) {
                    val normalized = normalizeReading(reading)
                    if (normalized.firstOrNull() == typed[index]) {
                        initial = true
                        if (normalized.length == 1) exact = true
                    }
                }
                if (!initial) return alignmentPenalty(input, word, source, fuzzyWeight)
                full = full && exact
            }
            if (!full) return -FUZZY_PENALTY
        }
        return alignmentPenalty(input, word, source, fuzzyWeight)
    }

    /** Full result, including the syllable split that matched, for debugging and tests. */
    fun align(
        input: String,
        word: String,
        source: ReadingSource = HANDWRITING,
        fuzzyWeight: ((String) -> Double)? = null,
    ): Alignment {
        val typed = normalizeInput(input) ?: return Alignment(UNKNOWN_READING, emptyList())
        if (word.isEmpty()) return Alignment(UNKNOWN_READING, emptyList())

        val count = word.length
        val spellings = ArrayList<List<Spelling>>(count)
        for (char in word) {
            val raw = source.readingsOf(char)
            if (raw.isNullOrEmpty()) return Alignment(UNKNOWN_READING, emptyList())
            val toneless = raw.asSequence()
                .map(::normalizeReading)
                .filter { it.isNotEmpty() }
                .distinct()
                .toList()
            if (toneless.isEmpty()) return Alignment(UNKNOWN_READING, emptyList())
            spellings += spellingsOf(toneless)
        }

        val memo = Array(count + 1) { IntArray(typed.length + 1) }
        if (!canAlign(spellings, typed, 0, 0, memo)) return Alignment(MISALIGNED, emptyList())

        val matched = ArrayList<String>(count)
        val usedPairs = LinkedHashSet<FuzzyPair>()
        var position = 0
        for (index in 0 until count) {
            var best: Spelling? = null
            var bestCost = Double.MAX_VALUE
            for (spelling in spellings[index]) {
                if (position + spelling.text.length > typed.length) continue
                if (!typed.startsWith(spelling.text, position)) continue
                if (!canAlign(spellings, typed, index + 1, position + spelling.text.length, memo)) continue
                val cost = spelling.pairs.sumOf { 1.0 - weightOf(it, fuzzyWeight) }
                if (cost < bestCost - 1e-9) {
                    bestCost = cost
                    best = spelling
                }
                // An exact spelling cannot be beaten; stop looking at this character.
                if (cost <= 1e-9) break
            }
            val chosen = best ?: return Alignment(MISALIGNED, emptyList())
            matched += chosen.syllable
            usedPairs += chosen.pairs
            position += chosen.text.length
        }

        val penalty = when {
            usedPairs.isEmpty() || fuzzyWeight == null -> ALIGNED
            else -> {
                val weakest = usedPairs.minOf { weightOf(it, fuzzyWeight) }
                -FUZZY_PENALTY * (1.0 - weakest)
            }
        }
        return Alignment(penalty, matched, usedPairs.toList())
    }

    /** True when the candidate readings cover the typed run. */
    fun matches(input: String, word: String, source: ReadingSource = HANDWRITING): Boolean =
        align(input, word, source).isAligned

    /**
     * Fuzzy pairs that [typedPiece] and [syllable] have to bridge, or `null` when they do not
     * match at all. An exact match returns an empty list; fuzziness that has no learner entry
     * (`f/h`, `r/l`, `ü/u/v`, `ong/on`) also returns an empty list.
     */
    internal fun pairsBetween(typedPiece: String, syllable: String): List<FuzzyPair>? {
        if (typedPiece == syllable) return emptyList()
        return spellingsOf(listOf(syllable)).firstOrNull { it.text == typedPiece }?.pairs
    }

    /**
     * One legal surface form of a syllable plus the fuzzy pairs it had to cross to get there.
     * [syllable] is the table reading, kept for the returned alignment.
     */
    private data class Spelling(
        val text: String,
        val syllable: String,
        val pairs: List<FuzzyPair>,
    )

    private fun spellingsOf(syllables: List<String>): List<Spelling> {
        val out = ArrayList<Spelling>(syllables.size * 4)
        val seen = HashSet<String>()
        for (syllable in syllables) {
            for (spelling in spellingsOf(syllable)) {
                if (seen.add(spelling.text)) out += spelling
            }
        }
        return out
    }

    private fun spellingsOf(syllable: String): List<Spelling> {
        val (initial, final) = splitInitial(syllable)
        val initials = ArrayList<Pair<String, List<FuzzyPair>>>(2)
        initials += initial to emptyList()
        when (initial) {
            "zh" -> initials += "z" to listOf(FuzzyPair.INITIAL_ZH_Z)
            "ch" -> initials += "c" to listOf(FuzzyPair.INITIAL_CH_C)
            "sh" -> initials += "s" to listOf(FuzzyPair.INITIAL_SH_S)
            "n" -> initials += "l" to listOf(FuzzyPair.INITIAL_N_L)
            "l" -> initials += "n" to listOf(FuzzyPair.INITIAL_N_L)
            // Accepted by the engine but not learned: no learner entry for these.
            "f" -> initials += "h" to emptyList()
            "h" -> initials += "f" to emptyList()
            "r" -> initials += "l" to emptyList()
        }

        val finals = ArrayList<Pair<String, List<FuzzyPair>>>(4)
        finals += final to emptyList()
        when (final) {
            "v" -> finals += "u" to emptyList()
            "u" -> finals += "v" to emptyList()
            "ve" -> finals += "ue" to emptyList()
            "ue" -> finals += "ve" to emptyList()
            "vn" -> finals += "un" to emptyList()
            "un" -> finals += "vn" to emptyList()
        }
        if (final.length > 1 && final.endsWith("g")) {
            val dropped = final.dropLast(1)
            val droppedPairs: List<FuzzyPair> =
                finalPair(final, dropped)?.let { listOf(it) } ?: emptyList()
            finals += dropped to droppedPairs
        }

        val out = ArrayList<Spelling>(initials.size * finals.size)
        for ((typedInitial, initialPairs) in initials) {
            for ((typedFinal, finalPairs) in finals) {
                // A final may not disappear entirely; `initials` never contains an empty final, so
                // this only guards against malformed table readings.
                if (typedFinal.isEmpty()) continue
                out += Spelling(
                    text = typedInitial + typedFinal,
                    syllable = syllable,
                    pairs = initialPairs + finalPairs,
                )
            }
        }
        return out
    }

    private fun weightOf(pair: FuzzyPair, fuzzyWeight: ((String) -> Double)?): Double {
        val raw = fuzzyWeight?.invoke(pair.key) ?: return 0.0
        if (!raw.isFinite()) return 0.0
        return raw.coerceIn(0.0, 1.0)
    }

    /**
     * `dp[index][position]`: can characters `index..` cover `typed[position..]`? `0` unknown,
     * `1` impossible, `2` possible. The table is small (a candidate word is at most a handful of
     * characters), so a plain memoised recursion is enough.
     */
    private fun canAlign(
        spellings: List<List<Spelling>>,
        typed: String,
        index: Int,
        position: Int,
        memo: Array<IntArray>,
    ): Boolean {
        if (index == spellings.size) return position == typed.length
        val cached = memo[index][position]
        if (cached != 0) return cached == 2
        var aligned = false
        for (spelling in spellings[index]) {
            val end = position + spelling.text.length
            if (end > typed.length) continue
            if (!typed.startsWith(spelling.text, position)) continue
            if (canAlign(spellings, typed, index + 1, end, memo)) {
                aligned = true
                break
            }
        }
        memo[index][position] = if (aligned) 2 else 1
        return aligned
    }

    internal fun normalizeInput(input: String): String? {
        if (input.isEmpty()) return null
        val builder = StringBuilder(input.length)
        for (char in input.lowercase()) {
            when {
                char in 'a'..'z' -> builder.append(char)
                char == 'ü' -> builder.append('v')
                char == '\'' || char == ' ' || char == '|' || char == '\t' || char == '·' -> Unit
                else -> return null
            }
        }
        return builder.toString().ifEmpty { null }
    }

    /** Drop tone marks and map `ü` to `v`, so `háng` -> `hang`, `nǚ` -> `nv`. */
    internal fun normalizeReading(raw: String): String {
        val builder = StringBuilder(raw.length)
        for (char in raw.lowercase()) {
            val folded = foldTone(char)
            when {
                folded == null -> Unit
                folded in 'a'..'z' -> builder.append(folded)
                folded == 'ü' -> builder.append('v')
                else -> Unit
            }
        }
        return builder.toString()
    }

    /** One tone-marked letter to its plain spelling; null drops separators and stray marks. */
    private fun foldTone(char: Char): Char? = when (char) {
        'ā', 'á', 'ǎ', 'à' -> 'a'
        'ē', 'é', 'ě', 'è', 'ê' -> 'e'
        'ī', 'í', 'ǐ', 'ì' -> 'i'
        'ō', 'ó', 'ǒ', 'ò' -> 'o'
        'ū', 'ú', 'ǔ', 'ù' -> 'u'
        'ǖ', 'ǘ', 'ǚ', 'ǜ', 'ü' -> 'v'
        'ń', 'ň', 'ǹ' -> 'n'
        'ḿ' -> 'm'
        else -> char
    }

    private val INITIALS = listOf(
        "zh", "ch", "sh", "b", "p", "m", "f", "d", "t", "n", "l", "g", "k", "h",
        "j", "q", "x", "r", "z", "c", "s", "y", "w",
    )

    private fun splitInitial(syllable: String): Pair<String, String> {
        for (initial in INITIALS) {
            if (syllable.startsWith(initial)) {
                return initial to syllable.substring(initial.length)
            }
        }
        return "" to syllable
    }

    /**
     * `an/ang`, `en/eng`, `in/ing` and their `i`/`u`-prefixed forms (`ian/iang`, `uan/uang`) all
     * reduce to the same `-g` ending difference; other `ng` finals are accepted but not learned.
     */
    private fun finalPair(left: String, right: String): FuzzyPair? {
        val base = when {
            left.length == right.length + 1 && left.endsWith("g") && left.dropLast(1) == right -> right
            right.length == left.length + 1 && right.endsWith("g") && right.dropLast(1) == left -> left
            else -> return null
        }
        return when {
            base.endsWith("an") -> FuzzyPair.FINAL_AN_ANG
            base.endsWith("en") -> FuzzyPair.FINAL_EN_ENG
            base.endsWith("in") -> FuzzyPair.FINAL_IN_ING
            else -> null
        }
    }
}
