/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

/**
 * E2: merge adjacent short nine-key fragments into longer, more word-like fragments.
 *
 * The sentence path splits a digit run into sections and renders the section's first word as the
 * sentence chip (`zhendehaoyonglema` -> 「真的」「好」「用」「了」「吗」). Short sections are
 * individually correct but read as fragments, which is why the first chip can look odd. This
 * kernel offers **additional** candidates made by concatenating adjacent fragments
 * (「真的」+「好」 -> 「真的好」). It never removes or reorders the caller's pieces: callers append
 * the result to the existing candidate list and keep their own ordering policy.
 *
 * Contract:
 * * [merge] keeps the input order of the merged candidates (left to right by start index);
 * * a merge is emitted only when the concatenated text has at least [MIN_MERGED_CJK] Chinese
 *   characters **and** is not shorter (in Chinese characters) than the pieces it replaces. The
 *   second check is a loss guard: a future normalisation that dropped a character must not
 *   silently shorten the user's text;
 * * only all-Chinese, non-blank pieces can merge. Anything containing punctuation, letters,
 *   digits, emoji or embedded whitespace is left alone (「含标点不合并」);
 * * duplicates are dropped, and a merged text that already exists verbatim as one of the input
 *   pieces is skipped — it would just repeat a chip the strip already shows;
 * * at most [MAX_MERGED] candidates are returned, so a long run cannot flood the strip;
 * * a window shorter than two, or longer than the input, produces nothing. Callers never get an
 *   exception, so a bad preference value cannot crash the keyboard.
 *
 * The object is pure Kotlin: no files, no Android types, no mutable global state. Every edge case
 * (empty list, single piece, all-blank pieces, punctuation) has a defined answer, and the whole
 * thing is JVM-testable.
 *
 * ## Wiring suggestion (deliberately NOT wired here)
 *
 * Input pieces should be the chosen split's section words, not the finished candidate list.
 * In `NineKeySentenceKeyboard.publishLocalCandidates()`, right after
 * `val plan = segmentedPlan(buffer)` (currently
 * `app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/NineKeySentenceKeyboard.kt:2255`),
 * take `plan?.sections?.mapNotNull { it.words.firstOrNull() }` and call
 * [merge] with the user's preferred window. Insert the result **after** the whole-sentence
 * `dpSentences` and before/after the per-word candidates according to the ranking review, but
 * keep it additive: `LinkedHashSet` already dedupes against the existing list at the publish
 * site. Risks to review when wiring: (1) merged chips have no `consumedDigits`, so they must be
 * committed as plain text (clearing the whole buffer) rather than as a `NineKeySegmentedCandidates`
 * chip; (2) do not feed engine words or emoji back in as pieces — `merge` only accepts Chinese
 * text and would drop them, which is intended but hides a wiring bug; (3) cap the post-merge list
 * with `NineKeyResultLimits.TierQuotas.TOTAL_MAX` because [MAX_MERGED] only bounds this kernel's
 * own output; (4) the 三字 threshold means a two-piece fragment such as 「好」+「用」 is never
 * emitted — that is deliberate (it would recreate the fragmentation), not a bug.
 */
internal object NineKeySegmentMerge {

    /** Hard ceiling on newly added candidates, independent of [window]. */
    const val MAX_MERGED = 3

    /** A merge must span at least this many Chinese characters ("更像词", not another fragment). */
    const val MIN_MERGED_CJK = 3

    /**
     * One fragment taking part in the merge.
     *
     * @property syllables reading of the fragment (`zhen de` -> `["zhen", "de"]`); may be empty
     *   when the caller only has display text. Concatenated in order for a merged [Piece].
     * @property text displayed Chinese fragment. Must be all-Chinese to take part in a merge.
     */
    data class Piece(
        val syllables: List<String>,
        val text: String,
    )

    /**
     * Merge exactly [window] adjacent pieces into one candidate each.
     *
     * The input is never mutated and its pieces are never returned in place of the merge result:
     * this function only describes what to **add**. Text that is blank, non-Chinese or contains
     * punctuation disables every window it belongs to.
     *
     * @param pieces fragment texts, in the order they appear in the sentence
     * @param window number of adjacent pieces to concatenate; values below 2 are a no-op
     * @return at most [MAX_MERGED] merged texts, left to right, without duplicates
     */
    fun merge(pieces: List<String>, window: Int = 2): List<String> =
        mergePieces(pieces.map { Piece(syllables = emptyList(), text = it) }, window)
            .map { it.text }

    /**
     * [Piece]-aware variant for the wiring path: the merged piece's [Piece.syllables] is the
     * concatenation of the source readings, so the chip can still show/commit its reading.
     * Behaviour is otherwise identical to [merge].
     */
    fun mergePieces(pieces: List<Piece>, window: Int = 2): List<Piece> {
        if (window < 2 || pieces.size < window) return emptyList()

        val originalTexts = HashSet<String>(pieces.size * 2)
        pieces.forEach { originalTexts.add(it.text.trim()) }
        val emitted = HashSet<String>(MAX_MERGED * 2)
        val result = ArrayList<Piece>(MAX_MERGED)

        // Left to right so the result follows the sentence order and the cap keeps the earliest
        // (most context-bearing) merges.
        for (start in 0..pieces.size - window) {
            val span = pieces.subList(start, start + window)
            if (span.any { !isMergeable(it.text) }) continue

            val mergedText = buildString {
                span.forEach { append(it.text.trim()) }
            }
            val mergedCjk = cjkLength(mergedText)
            if (mergedCjk < MIN_MERGED_CJK) continue
            // Loss guard: with all-Chinese inputs this is an equality, but a future normalisation
            // must never make the merged chip shorter than the characters it replaces.
            if (mergedCjk < span.sumOf { cjkLength(it.text) }) continue
            // The strip already shows this text; adding it again would just duplicate a chip.
            if (mergedText in originalTexts) continue
            if (!emitted.add(mergedText)) continue

            result += Piece(
                syllables = span.flatMap { it.syllables },
                text = mergedText,
            )
            if (result.size >= MAX_MERGED) break
        }
        return result
    }

    /** A piece may merge only when trimming leaves pure Chinese text (no punctuation/spaces). */
    private fun isMergeable(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        var index = 0
        while (index < trimmed.length) {
            val codePoint = trimmed.codePointAt(index)
            if (!isCjk(codePoint)) return false
            index += Character.charCount(codePoint)
        }
        return true
    }

    private fun cjkLength(text: String): Int {
        var count = 0
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            if (isCjk(codePoint)) count++
            index += Character.charCount(codePoint)
        }
        return count
    }

    /**
     * CJK ideograph ranges, checked explicitly instead of via [Character.UnicodeScript] so the
     * helper does not depend on API level 24+ when this kernel is eventually wired into the app.
     */
    private fun isCjk(codePoint: Int): Boolean =
        codePoint in 0x4E00..0x9FFF || // CJK Unified Ideographs
            codePoint in 0x3400..0x4DBF || // Extension A
            codePoint in 0xF900..0xFAFF || // Compatibility Ideographs
            codePoint in 0x20000..0x2FA1F || // Extensions B–F + supplement
            codePoint in 0x30000..0x323AF // Extension G–H
}
