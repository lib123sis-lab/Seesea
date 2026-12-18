/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.expanded

import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars

/**
 * m0333: single characters of a complete syllable in the expanded grid.
 *
 * The t9 index bucket of a whole syllable (`5464` for ling) can be missing its common single
 * characters — `铃` is absent from the `5464` bucket, so a `ling` remainder never offers it even
 * though `syllable-chars.tsv` has the reading. [charsFor] reuses that table and this object splices
 * the characters into the first engine page: after the leading run of multi-character words (same
 * code words) and before the remaining engine rows (rare characters), with negative chip indices so
 * a tap commits the character through the shared `selectionAction` auxiliary path.
 *
 * All lookups are injected so this stays a pure JVM-tested helper; the paging source passes
 * [SingleSyllableChars]'s functions.
 */
internal object ExpandedSyllableChars {

    /** Limit only ambiguous digit-based guesses, never an exact spelled syllable. */
    const val MAX_CHARS = 10

    /** Negative index range owned by these chips, below every other auxiliary chip base. */
    const val CHAR_INDEX_BASE = -107_000

    /** Word rows that may stay ahead of the spliced characters so they land on the first page. */
    const val LEADING_SLOTS = 3

    /**
     * The t9 digits for [query] when it is a complete pinyin syllable known to [hasReading],
     * otherwise `null`. A remainder like `lin g` or `n` never produces characters.
     */
    fun completeSyllable(
        query: String,
        hasReading: (String) -> Boolean,
        encodeDigits: (String) -> String,
    ): String? {
        val syllable = query.trim().lowercase()
        if (syllable.isEmpty() || syllable.length > 6) return null
        if (syllable.any { it !in 'a'..'z' }) return null
        val known = runCatching { hasReading(syllable) }.getOrDefault(false)
        if (!known) return null
        val digits = runCatching { encodeDigits(syllable) }.getOrDefault("").trim()
        return digits.ifEmpty { null }
    }

    /** Characters for a complete syllable, in the table's common-to-rare order. */
    fun charsFor(digits: String, limit: Int = MAX_CHARS): List<String> {
        if (digits.isEmpty() || digits.any { it !in '2'..'9' }) return emptyList()
        return runCatching { SingleSyllableChars.charsForDigits(digits, limit) }
            .getOrDefault(emptyList())
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    /**
     * Splices [chars] into [engine] after the leading run of multi-character words. Existing rows
     * are never duplicated; a list that starts with single characters puts the table characters
     * first, ahead of the engine's rare-character rows. Indices are [CHAR_INDEX_BASE] minus slot.
     */
    fun merge(
        engine: List<CandidateEntry>,
        chars: List<String>,
        indexBase: Int = CHAR_INDEX_BASE,
    ): List<CandidateEntry> {
        if (chars.isEmpty()) return engine
        val seen = engine.mapTo(HashSet(engine.size * 2 + 1)) { it.text }
        val fresh = LinkedHashSet<String>(chars.size)
        for (raw in chars) {
            val text = raw.trim()
            if (text.isNotEmpty() && seen.add(text)) fresh.add(text)
        }
        if (fresh.isEmpty()) return engine
        var insertAt = 0
        while (insertAt < engine.size &&
            engine[insertAt].text.codePointCount(0, engine[insertAt].text.length) > 1
        ) {
            insertAt++
        }
        // A whole-run remainder (`tiaotiaoling`) is answered with multi-character words only, so
        // the loop above would park the characters behind every engine row — usually past the
        // first page, which is exactly where `铃` has to be. Keep at most LEADING_SLOTS word rows
        // ahead of them instead of the whole run.
        insertAt = insertAt.coerceAtMost(LEADING_SLOTS)
        val rows = fresh.mapIndexed { slot, text -> CandidateEntry(indexBase - slot, text) }
        // Keep native alternatives reachable before the long tail of rare characters.
        val front = minOf(24, rows.size)
        return engine.subList(0, insertAt) + rows.subList(0, front) +
            engine.subList(insertAt, engine.size) + rows.subList(front, rows.size)
    }

    /** Convenience for the paging source: trailing syllable of [query] -> characters. */
    fun charsForQuery(
        query: String,
        limit: Int = Int.MAX_VALUE,
        exactReading: (String) -> List<String> = SingleSyllableChars::exactCharacters,
    ): List<String> {
        // The remainder carries the whole run (`tiaotiaoling`); only its tail can be one syllable.
        val text = query.trim().lowercase()
        // A spelled-out reading is unambiguous. Converting it to digits first would
        // mix unrelated readings such as hao and gan in the same 26-key grid.
        if (text.length in 2..6 && text.all { it in 'a'..'z' }) {
            val exact = exactReading(text)
            if (exact.isNotEmpty()) return exact.take(limit.coerceAtLeast(0))
        }
        for (length in minOf(6, text.length) downTo 1) {
            val digits = completeSyllable(
                query = text.takeLast(length),
                hasReading = { reading -> SingleSyllableChars.hasReading(reading) },
                encodeDigits = { value -> NineKeyCandidateRules.encodeDigits(value) },
            ) ?: continue
            return charsFor(digits, minOf(MAX_CHARS, limit))
        }
        return emptyList()
    }
}
