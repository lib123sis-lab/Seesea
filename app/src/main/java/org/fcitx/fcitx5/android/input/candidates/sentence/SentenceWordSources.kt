/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.sentence

import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules

/**
 * Extra word sources for the 26-key sentence path.
 *
 * [org.fcitx.fcitx5.android.input.candidates.sentence.SentenceCandidates] builds one slot per syllable and only ever
 * sees single characters, so a whole-run word the user actually uses (九键表里的 2–4 字词、
 * 热词包、学习库) never becomes a sentence candidate. This object turns a syllable run into
 * whole-run words from three P0-2 sources, and can also expose them as a
 * lattice lookup callback.
 *
 * Everything here is pure Kotlin: the callers inject table/热词/学习 lookups as lambdas, so the
 * logic is JVM-testable and never touches Android. Lookups are expected to be indexed
 * (`NineKeyFull.exactEntries` is a binary search); this object only filters and dedupes.
 *
 * Contract:
 * * at least [MIN_SYLLABLES] and at most [MAX_SYLLABLES] syllables, otherwise empty;
 * * a word is accepted only when it is all CJK and has exactly one code point per syllable;
 * * order: table, then hotwords, then learning; duplicates keep the first occurrence;
 * * result is capped at [limit] and at [MAX_EXTRA_WORDS];
 * * a throwing provider degrades to "no words from that source", never an exception.
 */
internal object SentenceWordSources {

    const val MAX_EXTRA_WORDS = 64
    const val MAX_PER_SOURCE = 24
    const val MIN_SYLLABLES = 2
    const val MAX_SYLLABLES = 6

    /** Longest run the lattice lookup is asked for; matches the decoder's word ceiling. */
    const val MAX_WORD_SYLLABLES = 4

    /** Exact-pinyin words taken from each half of a two-part combination. */
    private const val MAX_COMPOSE_WORDS = 4

    /** Lowercase letters of a run, the key used by the hotword / learning tables. */
    fun lettersOf(syllables: List<String>): String =
        syllables.joinToString(separator = "") { it.trim().lowercase() }

    /**
     * The t9 digits of a whole run (`ni hao` -> `64426`), or `null` when a syllable is not a
     * plain pinyin spelling. Whitespace around a syllable is ignored.
     */
    fun digitCodeOf(syllables: List<String>): String? {
        if (syllables.isEmpty()) return null
        val out = StringBuilder(syllables.size * 4)
        for (raw in syllables) {
            val syllable = raw.trim().lowercase()
            if (syllable.isEmpty() || syllable.any { it !in 'a'..'z' }) return null
            val digits = NineKeyCandidateRules.encodeDigits(syllable)
            if (digits.isEmpty()) return null
            out.append(digits)
        }
        return out.toString()
    }

    /**
     * Whole-run words matching [syllables], best source first.
     *
     * @param tableWords exact t9 code -> words (`NineKeyFull.appendExact` wrapper)
     * @param hotwordWords pinyin run (`changjiangdaxue`) -> hotword words
     * @param learningWords pinyin run -> words the user committed before
     * @param tableEntries exact t9 code -> (word, pinyin) pairs. When supplied, entries whose
     *   pinyin matches the run are included. Two-part combinations (行吧 + 行吧 -> 行吧行吧)
     *   use the exact readings of both halves.
     * @param collectCombination optionally receives assembled alternatives separately from whole
     *   dictionary and learned entries. Both sets share the same candidate limit.
     */
    fun extraWords(
        syllables: List<String>,
        limit: Int = MAX_EXTRA_WORDS,
        tableWords: (digits: String) -> List<String> = { emptyList() },
        hotwordWords: (pinyin: String) -> List<String> = { emptyList() },
        learningWords: (pinyin: String) -> List<String> = { emptyList() },
        tableEntries: (digits: String) -> List<Pair<String, String>> = { emptyList() },
        collectCombination: ((String) -> Unit)? = null,
    ): List<String> {
        val syllableCount = syllables.size
        if (syllableCount !in MIN_SYLLABLES..MAX_SYLLABLES) return emptyList()
        val cap = minOf(limit, MAX_EXTRA_WORDS)
        if (cap <= 0) return emptyList()
        val letters = lettersOf(syllables)
        if (letters.isEmpty()) return emptyList()
        val code = digitCodeOf(syllables)

        val words = LinkedHashSet<String>(minOf(cap, MAX_PER_SOURCE))
        val entries = code?.let { safe { tableEntries(it) }.orEmpty() }.orEmpty()
        if (entries.isNotEmpty()) {
            for ((word, pinyin) in entries) {
                if (words.size >= minOf(cap, MAX_PER_SOURCE)) break
                if (matchesReading(pinyin, syllables, letters) && acceptWholeRun(word, syllableCount)) {
                    words.add(word)
                }
            }
        } else if (code != null) {
            for (word in safe { tableWords(code) }.orEmpty()) {
                if (words.size >= cap) break
                if (acceptWholeRun(word, syllableCount)) words.add(word)
            }
        }
        collect(hotwordWords, letters, syllableCount, cap, words)
        collect(learningWords, letters, syllableCount, cap, words)
        if (syllableCount >= 4 && words.size < cap) {
            // Known whole phrases keep their source even if the same text can be assembled.
            val combined = composeTwoParts(syllables, tableEntries, maxAdded = cap - words.size, excluded = words)
            if (collectCombination == null) words.addAll(combined)
            else combined.forEach(collectCombination)
        }
        return words.take(cap)
    }

    // fan'gan and fang'an have identical letters and digit codes.
    private val separators = Regex("[’'\\s·|]+")
    internal fun matchesReading(raw: String, path: List<String>, letters: String = lettersOf(path)): Boolean {
        val spelling = raw.trim().lowercase()
        if (!separators.containsMatchIn(spelling)) return spelling == letters
        val parts = spelling.split(separators)
        return parts.size == path.size && parts.indices.all { parts[it] == path[it].trim().lowercase() }
    }

    /**
     * Two-part combinations from exact-pinyin table words (行吧 + 行吧 -> 行吧行吧). The halves
     * come from the table's order, never from the engine's first choice, and a balanced split is
     * tried first (`n / 2`) so 4-syllable runs compose the natural 2+2 word pair.
     */
    private fun composeTwoParts(
        syllables: List<String>,
        tableEntries: (digits: String) -> List<Pair<String, String>>,
        maxAdded: Int,
        excluded: Set<String>,
    ): List<String> {
        if (maxAdded <= 0 || syllables.size < 4) return emptyList()
        val splits = LinkedHashSet<Int>(syllables.size)
        splits.add(syllables.size / 2)
        for (split in 2..syllables.size - 2) splits.add(split)
        val out = LinkedHashSet<String>(maxAdded)
        for (split in splits) {
            if (out.size >= maxAdded) break
            val heads = exactWords(syllables.subList(0, split), tableEntries, MAX_COMPOSE_WORDS)
            if (heads.isEmpty()) continue
            val tails = exactWords(syllables.subList(split, syllables.size), tableEntries, MAX_COMPOSE_WORDS)
            if (tails.isEmpty()) continue
            if (syllables.size >= 5) {
                val model = org.fcitx.fcitx5.android.data.lm.WordBigramProvider.get()
                val pos = org.fcitx.fcitx5.android.data.ranking.JiebaPos.current
                val selected = longPairs(heads, tails, excluded.isEmpty(), pos::posOf) { left, right ->
                    model != null && model.isLoaded && model.bigram(left, right) < 0f
                }
                for (word in selected) {
                    if (word !in excluded) out.add(word)
                    if (out.size >= maxAdded) return out.toList()
                }
                continue
            }
            for (head in heads) {
                for (tail in tails) {
                    if (out.size >= maxAdded) return out.toList()
                    val combined = head + tail
                    if (combined !in excluded) out.add(combined)
                }
            }
        }
        return out.toList()
    }

    // Check the actual boundary. A frequent pair elsewhere in the sentence cannot
    // justify every homophone. Keep one fallback per split only without a whole phrase.
    internal fun longPairs(
        heads: List<String>, tails: List<String>, fallback: Boolean,
        tag: (String) -> String?, linked: (String, String) -> Boolean,
    ): List<String> {
        val supported = ArrayList<String>()
        for (left in heads) for (right in tails) {
            if (left == right || linked(left, right)) supported.add(left + right)
        }
        if (supported.isNotEmpty() || !fallback) return supported
        val left = heads.first()
        val right = if (left.last() in "去到回") {
            tails.firstOrNull { tag(it) == "ns" || tag(it) == "v" }
        } else null
        return listOf(left + (right ?: tails.first()))
    }

    // Recover an action in a colloquial question from two overlapping
    // dictionary pairs. Never guess a missing syllable or choose between verbs.
    internal fun modalQuestion(path: List<String>,
        table: (String) -> List<Pair<String, String>>, pos: (String) -> String?): String? {
        val objectWord = when {
            path.size == 4 && path[3] == "sha" -> "啥"
            path.size == 5 && path[3] == "shen" && path[4] == "me" -> "什么"
            else -> return null
        }
        if (pos(objectWord) != "r" || path.take(3).any { it.length < 2 }) return null
        fun pair(start: Int): List<String> {
            val part = path.subList(start, start + 2)
            val reading = part.joinToString("'")
            return exactWords(part, { key -> table(key).filter { it.second == reading } }, 24)
        }
        val subject = pair(0).singleOrNull { it.length == 2 && it[0] in "我你您他她" &&
            it[1] in "想要能会" } ?: return null
        val predicate = pair(1).singleOrNull { it.length == 2 && it[0] == subject[1] &&
            pos(it.takeLast(1))?.startsWith("v") == true } ?: return null
        return subject + predicate.last() + objectWord
    }

    private fun exactWords(
        part: List<String>,
        tableEntries: (digits: String) -> List<Pair<String, String>>,
        limit: Int,
    ): List<String> {
        val code = digitCodeOf(part) ?: return emptyList()
        val letters = lettersOf(part)
        return safe { tableEntries(code) }.orEmpty()
            .asSequence()
            .filter { (word, pinyin) ->
                matchesReading(pinyin, part, letters) && acceptWholeRun(word, part.size)
            }
            .map { it.first }
            .distinct()
            .take(limit)
            .toList()
    }

    /**
     * A lookup callback for the sentence lattice.
     *
     * The lattice asks for keys joined with `'` (`bu`, `bu'xiang`, `bu'xiang'li'jie`); a one-syllable
     * key goes through [singleCharWords] (one char per syllable), multi-syllable keys reuse the
     * same three sources as [extraWords] with table > hotword > learning scores.
     */
    fun latticeLookup(
        tableWords: (digits: String) -> List<String> = { emptyList() },
        hotwordWords: (pinyin: String) -> List<String> = { emptyList() },
        learningWords: (pinyin: String) -> List<String> = { emptyList() },
        singleCharWords: (digits: String) -> List<String> = { emptyList() },
    ): (String) -> List<Pair<String, Double>> = { run ->
        lookupRun(run, tableWords, hotwordWords, learningWords, singleCharWords)
    }

    private fun lookupRun(
        run: String,
        tableWords: (String) -> List<String>,
        hotwordWords: (String) -> List<String>,
        learningWords: (String) -> List<String>,
        singleCharWords: (String) -> List<String>,
    ): List<Pair<String, Double>> {
        val parts = run.split('\'')
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
        if (parts.isEmpty() || parts.size > MAX_WORD_SYLLABLES) return emptyList()
        val syllableCount = parts.size
        val code = digitCodeOf(parts) ?: return emptyList()
        val out = LinkedHashMap<String, Double>(8)
        if (syllableCount == 1) {
            for (word in safe { singleCharWords(code) }.orEmpty()) {
                if (acceptWholeRun(word, 1)) out.putIfAbsent(word, SOURCE_TABLE_SCORE)
            }
            for (word in safe { tableWords(code) }.orEmpty()) {
                if (out.size >= MAX_PER_SOURCE) break
                if (acceptWholeRun(word, 1)) out.putIfAbsent(word, SOURCE_TABLE_SCORE)
            }
            addScored(out, hotwordWords, lettersOf(parts), 1, SOURCE_HOTWORD_SCORE)
            addScored(out, learningWords, lettersOf(parts), 1, SOURCE_LEARNING_SCORE)
            return out.map { (word, score) -> word to score }
        }
        addScored(out, tableWords, code, syllableCount, SOURCE_TABLE_SCORE)
        addScored(out, hotwordWords, lettersOf(parts), syllableCount, SOURCE_HOTWORD_SCORE)
        addScored(out, learningWords, lettersOf(parts), syllableCount, SOURCE_LEARNING_SCORE)
        return out.map { (word, score) -> word to score }
    }

    private fun addScored(
        into: LinkedHashMap<String, Double>,
        source: (String) -> List<String>,
        key: String,
        syllableCount: Int,
        score: Double,
    ) {
        for (word in safe { source(key) }.orEmpty()) {
            if (into.size >= MAX_PER_SOURCE) return
            if (acceptWholeRun(word, syllableCount)) into.putIfAbsent(word, score)
        }
    }

    private fun collect(
        source: (String) -> List<String>,
        key: String,
        syllableCount: Int,
        cap: Int,
        into: LinkedHashSet<String>,
    ) {
        for (word in safe { source(key) }.orEmpty()) {
            if (into.size >= cap) return
            if (acceptWholeRun(word, syllableCount)) into.add(word)
        }
    }

    /** Character-count match plus "all CJK": a sentence chip must never be latin/number noise. */
    private fun acceptWholeRun(word: String, syllableCount: Int): Boolean {
        if (word.isBlank()) return false
        if (word.codePointCount(0, word.length) != syllableCount) return false
        var index = 0
        while (index < word.length) {
            val codePoint = word.codePointAt(index)
            if (codePoint !in 0x4E00..0x9FFF) return false
            index += Character.charCount(codePoint)
        }
        return true
    }

    private inline fun <T> safe(block: () -> T): T? = runCatching(block).getOrNull()

    private const val SOURCE_TABLE_SCORE = 1.0
    private const val SOURCE_HOTWORD_SCORE = 0.9
    private const val SOURCE_LEARNING_SCORE = 0.8
}
