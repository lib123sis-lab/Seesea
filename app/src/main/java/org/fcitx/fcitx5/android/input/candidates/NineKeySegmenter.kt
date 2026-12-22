/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy

import kotlin.math.ln

/**
 * Beams over a nine-key digit run, splitting it into pinyin syllables.
 *
 * Each syllable adds `ln(freq) - ln(total)` so a path with more syllables pays for every extra
 * split; the K highest-scoring paths are kept at each digit position. The winning path's
 * [Segmentation.preedit] is the syllable-separated string shown in the preedit strip, and its
 * initials are what the shipped word tables are keyed by (`ni hao` -> `nh` -> `64` -> 你好).
 *
 * Two fallbacks cover runs that the syllable inventory cannot explain:
 * [segmentGreedy] matches longest syllables left to right (cheap, deterministic), and
 * [segmentMixed] additionally lets a digit stand for a bare initial (three-plus syllable
 * abbreviations such as `kekge`), which keeps the preedit readable instead of dropping the run.
 *
 * ## Digit encoding boundary (shared with [NineKeyFull] and `tools/gen_t9_index.py`)
 *
 * - `t9-index.txt`: key = digits of the **initials** of every syllable. Query it for shorthand
 *   runs (`hh` -> 呵呵) and for whole-run matches whose digits happen to equal a word's initials.
 * - `t9-full.txt`: key = digits of the **complete** pinyin (`43943` -> 和谐/河蟹). Query it for
 *   exact and prefix lookups; the value carries `word|pinyin'pinyin` pairs.
 * - `ninekey/t9-abbrev.tsv`: hand-maintained long abbreviations (`49559397` ->
 *   关于莉莉周的一切) that would need far more context than a flat digit table can carry.
 *
 * The segmenter itself only needs the syllable inventory; candidate lookup (and therefore the
 * word tables) stays a separate concern (B69).
 */
internal object NineKeySegmenter {

    /** Beam width; kept for callers/tests that predate [SegmentOptions]. */
    const val TOP_K = NineKeyCandidateRules.Dp.TOP_K

    /** Kept for callers/tests; see [NineKeyCandidateRules.Dp.RELATIVE_SCORE_THRESHOLD]. */
    const val RELATIVE_SCORE_THRESHOLD = NineKeyCandidateRules.Dp.RELATIVE_SCORE_THRESHOLD

    /** Per-call knobs for [segment]; defaults reproduce the shipped ordering exactly. */
    data class SegmentOptions(
        val limit: Int = TOP_K,
        val relativeThreshold: Double = RELATIVE_SCORE_THRESHOLD,
        /**
         * Prefer fewer, longer syllables when paths score closely ("最长优先", B44). Default
         * ordering keeps score first and syllable count as the tie-breaker.
         */
        val preferLongest: Boolean = false,
        /**
         * Prefer paths built from syllables that have a single known reading ("单读音优先",
         * B45/B49). Useful for interactive probes; the default stays score-first.
         */
        val preferSingleReading: Boolean = false,
        val fuzzyMask: Int = CorrectionPolicy.ALL,
    )

    /** One way to split the digit run, best first when returned by [segment]. */
    data class Segmentation(val syllables: List<String>, val score: Double) {
        val preedit: String get() = syllables.joinToString(" ")
        val initials: String get() = buildString(syllables.size) {
            syllables.forEach { if (it.isNotEmpty()) append(it[0]) }
        }
    }

    /**
     * Letters a digit run most plausibly stands for (B41/B42), never the raw run.
     *
     * [fromCandidate] is true when a real candidate's initials produced [letters]; otherwise
     * each key fell back to the first letter of its most frequent syllable and the caller should
     * present it as a hint rather than as the user's literal input.
     */
    data class LettersHint(
        val letters: String,
        val groups: List<String>,
        val fromCandidate: Boolean,
    )

    private class Beam(val score: Double, val syllables: List<String>)

    private val KEY_LETTERS = listOf("abc", "def", "ghi", "jkl", "mno", "pqrs", "tuv", "wxyz")

    /**
     * @param digits digit run typed on the nine-key layout; non-digits are ignored
     * @param table syllable inventory loaded from `assets/ninekey/t9-syllables.tsv`
     * @param limit maximum number of segmentations returned
     * @param relativeThreshold drop paths this far below the best one (keeps the strip focused;
     *   the best path is always kept)
     */
    fun segment(
        digits: String,
        table: NineKeySyllables,
        limit: Int = TOP_K,
        relativeThreshold: Double = RELATIVE_SCORE_THRESHOLD
    ): List<Segmentation> = segment(digits, table, SegmentOptions(limit, relativeThreshold))

    /** [segment] with explicit DP options; the default options match the legacy overload. */
    fun segment(
        digits: String,
        table: NineKeySyllables,
        options: SegmentOptions,
    ): List<Segmentation> = PrefixSession().segment(digits, table, options)

    /** One keyboard, one edit run. Each non-terminal column is a pruned
     * dynamic-programming frontier. Reuse it only for an unchanged prefix. */
    internal class PrefixSession {
        private var previous = ""
        private var source: NineKeySyllables? = null
        private var settings: SegmentOptions? = null
        private var saved = emptyArray<ArrayList<Beam>>()

        fun clear() {
            previous = ""
            source = null
            saved = emptyArray()
        }

        fun segment(
            digits: String, table: NineKeySyllables, options: SegmentOptions = SegmentOptions()
        ): List<Segmentation> {
            val fuzzy = CorrectionPolicy(mask = options.fuzzyMask)
            val run = digits.filter { it in '2'..'9' }
            if (run.isEmpty() || options.limit <= 0) return emptyList()
            val maxCodeLength = table.maxCodeLength()
            if (maxCodeLength == 0) return emptyList()
            val logTotal = ln(table.totalFrequency.toDouble().coerceAtLeast(1.0))
            // Deletion needs an unpruned terminal column. Extend only the unchanged prefix.
            val shared = if (table === source && settings == options)
                minOf(run.lastIndex, previous.commonPrefixWith(run).length) else 0
            val beams = Array(run.length + 1) { i ->
                if (i in 1..shared) saved[i] else ArrayList<Beam>()
            }
            beams[0].add(Beam(0.0, emptyList()))
            for (position in maxOf(0, shared + 1 - maxCodeLength) until run.length) {
                val current = beams[position]
                if (current.isEmpty()) continue
                prune(current, options.limit)
                val maxLength = minOf(maxCodeLength, run.length - position)
                for (length in maxOf(1, shared + 1 - position)..maxLength) {
                    val code = run.substring(position, position + length)
                    val entries = table.entries(code)
                    if (entries.isEmpty()) continue
                    // One code maps to several syllables; near the root the table is dense, so cap
                    // the fan-out and keep the most frequent readings.
                    val take = if (length == 1) {
                        NineKeyCandidateRules.Dp.FAN_OUT_SINGLE
                    } else {
                        NineKeyCandidateRules.Dp.FAN_OUT_MULTI
                    }
                    val readings = entries.take(take)
                    val target = beams[position + length]
                    for (beam in current) {
                        for (entry in readings) {
                            val base = ln(entry.frequency.toDouble().coerceAtLeast(1.0)) - logTotal
                            target.add(Beam(beam.score + base, beam.syllables + entry.syllable))
                            // Fuzzy readings share the same digit code in nine-key (zi/zhi, si/shi,
                            // ci/chi, n/l, f/h...). Adding them as penalised edges here lets the
                            // very first segmentation offer both spellings, which is what the left
                            // column shows and what candidate lookup keys on.
                            val variants = if (fuzzy.mask == 0) emptyList() else NineKeyFuzzy.variants(entry.syllable)
                                .filter { fuzzy.permits(entry.syllable,it) }
                            for (variant in variants.take(NineKeyCandidateRules.Dp.FUZZY_VARIANTS)) {
                                target.add(Beam(beam.score + base + NineKeyFuzzy.PENALTY, beam.syllables + variant))
                            }
                        }
                    }
                    // Keep every intermediate bucket bounded as well: a long run would otherwise
                    // hold thousands of provisional paths.
                    if (target.size > options.limit * NineKeyCandidateRules.Dp.BEAM_BUDGET_FACTOR) {
                        prune(target, options.limit * NineKeyCandidateRules.Dp.BEAM_BUDGET_FACTOR)
                    }
                }
            }
            val ambiguous = if (options.preferSingleReading) ambiguousSyllables(table) else emptySet()
            if (run.length <= NineKeyCandidateRules.MAX_DIGITS) {
                previous = run
                source = table
                settings = options
                saved = beams
            } else clear()
            return ranked(beams[run.length], options, ambiguous)
        }
    }

    /**
     * Deterministic longest-match fallback: at each digit position take the longest code the
     * syllable table knows. Returns null when a digit cannot start any known syllable, so a
     * caller can fall through to [segmentMixed].
     */
    fun segmentGreedy(digits: String, table: NineKeySyllables): Segmentation? {
        val run = digits.filter { it in '2'..'9' }
        if (run.isEmpty()) return null
        val maxCodeLength = table.maxCodeLength()
        if (maxCodeLength == 0) return null
        val logTotal = ln(table.totalFrequency.toDouble().coerceAtLeast(1.0))
        val syllables = ArrayList<String>(run.length / 2 + 1)
        var score = 0.0
        var position = 0
        while (position < run.length) {
            var matched = false
            val maxLength = minOf(maxCodeLength, run.length - position)
            for (length in maxLength downTo 1) {
                val entries = table.entries(run.substring(position, position + length))
                if (entries.isEmpty()) continue
                val entry = entries.first()
                syllables += entry.syllable
                score += ln(entry.frequency.toDouble().coerceAtLeast(1.0)) - logTotal
                position += length
                matched = true
                break
            }
            if (!matched) return null
        }
        return Segmentation(syllables, score)
    }

    /**
     * Mixed fallback (#2/#11): a digit may be consumed either as a whole syllable code or as a
     * bare initial. Used only when [segment] and [segmentGreedy] find nothing, e.g. `53543`
     * (`kekge` / 克尔凯郭尔) where the first and last digits are initials.
     */
    fun segmentMixed(
        digits: String,
        table: NineKeySyllables,
        limit: Int = TOP_K
    ): List<Segmentation> {
        val run = digits.filter { it in '2'..'9' }
        if (run.isEmpty() || limit <= 0) return emptyList()
        val maxCodeLength = table.maxCodeLength()
        if (maxCodeLength == 0) return emptyList()
        val logTotal = ln(table.totalFrequency.toDouble().coerceAtLeast(1.0))
        val initialByDigit = initialLetters(table)
        val beams = Array(run.length + 1) { ArrayList<Beam>() }
        beams[0].add(Beam(0.0, emptyList()))
        for (position in run.indices) {
            val current = beams[position]
            if (current.isEmpty()) continue
            prune(current, limit)
            val maxLength = minOf(maxCodeLength, run.length - position)
            for (length in 1..maxLength) {
                val entries = table.entries(run.substring(position, position + length))
                if (entries.isEmpty()) continue
                val take = if (length == 1) {
                    NineKeyCandidateRules.Dp.FAN_OUT_SINGLE
                } else {
                    NineKeyCandidateRules.Dp.FAN_OUT_MULTI
                }
                val target = beams[position + length]
                for (beam in current) {
                    for (entry in entries.take(take)) {
                        target.add(
                            Beam(
                                beam.score + ln(entry.frequency.toDouble().coerceAtLeast(1.0)) - logTotal,
                                beam.syllables + entry.syllable
                            )
                        )
                    }
                }
                if (target.size > limit * NineKeyCandidateRules.Dp.BEAM_BUDGET_FACTOR) {
                    prune(target, limit * NineKeyCandidateRules.Dp.BEAM_BUDGET_FACTOR)
                }
            }
            // A digit with no one-digit syllable code can still stand for an initial. This stays
            // on the candidate side: a mixed split may name `s` for `shi`, and it must, or runs
            // like `hljdx` lose their chips. The preview strip is gated separately by
            // [NineKeyPreviewText], which rejects one-letter segments (`s zhen kuai le` -> `zs`).
            if (table.entries(run[position].toString()).isEmpty()) {
                val letter = initialByDigit[run[position]] ?: continue
                val target = beams[position + 1]
                for (beam in current) {
                    target.add(
                        Beam(
                            beam.score + NineKeyCandidateRules.Dp.INITIAL_PENALTY,
                            beam.syllables + letter.toString()
                        )
                    )
                }
                if (target.size > limit * NineKeyCandidateRules.Dp.BEAM_BUDGET_FACTOR) {
                    prune(target, limit * NineKeyCandidateRules.Dp.BEAM_BUDGET_FACTOR)
                }
            }
        }
        return ranked(beams[run.length], SegmentOptions(limit = limit), emptySet())
    }

    /**
     * Recover the letters behind a digit run (B41/B42) rather than presenting the DP split as
     * literal input. A real candidate's initials win; otherwise the first letter of each key's
     * most frequent syllable is used and [LettersHint.fromCandidate] stays false.
     */
    fun lettersHint(
        digits: String,
        table: NineKeySyllables,
        candidates: List<String> = emptyList(),
        pinyinOf: (String) -> String? = { null },
    ): LettersHint? {
        val run = digits.filter { it in '2'..'9' }
        if (run.isEmpty()) return null
        for (candidate in candidates) {
            val pinyin = pinyinOf(candidate) ?: continue
            val initials = compactInitials(pinyin) ?: continue
            if (initials.length != run.length) continue
            if (NineKeyCandidateRules.encodeDigits(initials) != run) continue
            return LettersHint(initials, initials.map { lettersFor(it) }, fromCandidate = true)
        }
        val fallback = StringBuilder(run.length)
        val initialByDigit = initialLetters(table)
        for (digit in run) {
            val letter = initialByDigit[digit] ?: return null
            fallback.append(letter)
        }
        return LettersHint(fallback.toString(), run.map { lettersFor(it) }, fromCandidate = false)
    }

    /** Resolve a displayed preedit back to its index in the raw (unselected-first) beam list. */
    fun segmentationIndex(preedits: List<String>, selected: String): Int =
        preedits.indexOfFirst { it == selected }

    /**
     * Initials shorthand that stands for one specific syllable split. On nine-key `he` and `ge`
     * share the code `43`, and the DP prefers the more frequent `ge`; `hh` (呵呵) must still read
     * back as `he he` instead of being flattened into a `g/h` variant. A split is only treated as
     * an abbreviation when its own first letters spell one of these keys and its syllables match
     * the expansion exactly, so unrelated runs that happen to start with `h` are untouched.
     */
    val abbreviations: Map<String, List<String>> = mapOf(
        "hh" to listOf("he", "he"),
    )

    /** The known syllable split for an initials shorthand, or null when it is not an abbreviation. */
    fun expandAbbreviation(initials: String): Segmentation? =
        abbreviations[initials]?.let { Segmentation(it, 0.0) }

    /**
     * Order-preserving boost of abbreviation-backed splits: `he he` (initials `hh`) moves ahead of
     * the `ge ge` / `ge he` / `he ge` beams the DP produced for the same `4343` run. Pass
     * `enabled = false` to keep the raw DP order (B49: abbreviation priority is configurable).
     */
    fun preferAbbreviations(
        source: List<Segmentation>,
        enabled: Boolean = true,
    ): List<Segmentation> {
        if (!enabled || source.size <= 1) return source
        val boosted = ArrayList<Segmentation>(source.size)
        val rest = ArrayList<Segmentation>(source.size)
        for (segmentation in source) {
            val expanded = expandAbbreviation(segmentation.initials)
            if (expanded != null && expanded.syllables == segmentation.syllables) {
                boosted += segmentation
            } else {
                rest += segmentation
            }
        }
        return if (boosted.isEmpty()) source else boosted + rest
    }

    /**
     * Order-preserving dedupe: identical syllable lists and identical rendered preedits collapse
     * into their first (best-scored) occurrence. [ranked] already de-duplicates by preedit, but
     * callers that merge several sources (DP beams + greedy + mixed) still need this.
     */
    fun distinct(source: List<Segmentation>): List<Segmentation> {
        val seenSyllables = HashSet<String>(source.size * 2)
        val seenPreedit = HashSet<String>(source.size * 2)
        return source.filter { segmentation ->
            seenSyllables.add(segmentation.syllables.joinToString("\u0000")) &&
                seenPreedit.add(segmentation.preedit)
        }
    }

    /**
     * Order-preserving dedupe for the 48 dp left column: rows that differ only after the first
     * [prefixSyllables] syllables render as the same clipped label (`bu zhi dan` / `bu zhi dao` /
     * `bu zhi dang` all show `bu zhi`), so only the highest-scoring row of each prefix group is
     * kept. The first row of the input always survives.
     */
    fun distinctForDisplay(
        source: List<Segmentation>,
        prefixSyllables: Int = 2,
    ): List<Segmentation> {
        val deduped = distinct(source)
        if (prefixSyllables <= 0 || deduped.size <= 1) return deduped
        val seenPrefix = HashSet<String>(deduped.size * 2)
        return deduped.filter { segmentation ->
            seenPrefix.add(segmentation.syllables.take(prefixSyllables).joinToString(" "))
        }
    }

    /**
     * First letter of the most frequent syllable starting with each digit.
     *
     * G77: deterministic. The previous version walked `table.codes()` — a `HashMap`-backed set —
     * and kept the first code met per digit, so `7` could resolve to `s` or `r` depending on
     * iteration order (and the preview could disagree with the candidate chips across restarts).
     * Now each digit takes the highest-frequency entry across *all* of its codes, ties broken
     * lexicographically, so the same table always yields the same letters.
     */
    private fun initialLetters(table: NineKeySyllables): Map<Char, Char> {
        val mapping = HashMap<Char, Char>(8)
        for (digit in '2'..'9') {
            var best: NineKeySyllables.Entry? = null
            for (code in table.codes()) {
                if (code.isEmpty() || code[0] != digit) continue
                val entry = table.entries(code).firstOrNull() ?: continue
                val current = best
                if (current == null || entry.frequency > current.frequency ||
                    (entry.frequency == current.frequency && entry.syllable < current.syllable)
                ) {
                    best = entry
                }
            }
            best?.syllable?.firstOrNull()?.let { mapping[digit] = it }
        }
        return mapping
    }

    /**
     * Spellings whose digit code can stand for more than one reading.
     *
     * A code is ambiguous when it either carries several table entries (`he`/`ge` under `43`) or
     * when one of its readings has a fuzzy respelling (`he` -> `fe`, both under `43`): the user's
     * digits alone cannot say which of them was meant. Paths through any of those spellings are
     * down-ranked when [SegmentOptions.preferSingleReading] is set, so a path built from
     * unambiguous codes (for example `g` + `e`) wins even though the ambiguous single syllable
     * scores higher.
     *
     * Fuzzy variants are generated by the DP, not read from [table], so they are not present in
     * [NineKeySyllables.entries] and must be added here explicitly.
     */
    private fun ambiguousSyllables(table: NineKeySyllables): Set<String> {
        val ambiguous = HashSet<String>(1024)
        for (code in table.codes()) {
            val entries = table.entries(code)
            val fuzzy = entries.flatMap { NineKeyFuzzy.variants(it.syllable) }
            if (entries.size > 1 || fuzzy.isNotEmpty()) {
                entries.forEach { ambiguous.add(it.syllable) }
                ambiguous.addAll(fuzzy)
            }
        }
        return ambiguous
    }

    private fun compactInitials(pinyin: String): String? {
        val syllables = pinyin.split('\'').filter { it.isNotBlank() }
        if (syllables.isEmpty()) return null
        val initials = StringBuilder(syllables.size)
        for (syllable in syllables) {
            val letter = syllable.firstOrNull { it in 'a'..'z' || it in 'A'..'Z' } ?: return null
            initials.append(letter.lowercaseChar())
        }
        return initials.toString()
    }

    private fun lettersFor(letter: Char): String {
        val digit = NineKeyCandidateRules.encodeDigits(letter.toString()).firstOrNull() ?: return ""
        val index = digit - '2'
        return KEY_LETTERS.getOrNull(index).orEmpty()
    }

    private fun ranked(
        beams: List<Beam>,
        options: SegmentOptions,
        ambiguous: Set<String>,
    ): List<Segmentation> {
        if (beams.isEmpty()) return emptyList()
        val sorted = when {
            options.preferLongest -> beams.sortedWith(
                compareBy<Beam> { it.syllables.size }
                    .thenByDescending { it.score }
                    .thenBy { it.syllables.joinToString(" ") }
            )
            options.preferSingleReading -> beams.sortedWith(
                compareBy<Beam> { beam -> beam.syllables.count { it in ambiguous } }
                    .thenByDescending { it.score }
                    .thenBy { it.syllables.size }
                    .thenBy { it.syllables.joinToString(" ") }
            )
            else -> beams.sortedWith(
                compareByDescending<Beam> { it.score }
                    .thenBy { it.syllables.size }
            )
        }.distinctBy { it.syllables.joinToString(" ") }
        val best = sorted.first().score
        return sorted.asSequence()
            .filter { best - it.score <= options.relativeThreshold }
            .take(options.limit)
            .map { Segmentation(it.syllables, it.score) }
            .toList()
    }

    private fun prune(beams: MutableList<Beam>, limit: Int) {
        if (beams.size <= limit) {
            beams.sortByDescending { it.score }
            return
        }
        beams.sortByDescending { it.score }
        while (beams.size > limit) beams.removeAt(beams.size - 1)
    }
}
