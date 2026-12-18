/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.ranking

/**
 * 二.5 wiring: the follow-up chip row the nine-key strip shows right after a commit.
 *
 * Two sources share the row: the bigram next-word predictions the keyboard already computes
 * (the stronger signal, at most [PREDICTION_SLOTS] rows) and the typed rows from
 * [AssociativeSuggestion] (punctuation / emoji / date fragments / formula snippets). The result
 * is deduplicated by text and clamped to [MAX_CHIPS], so a word commit never turns the strip
 * into a page; when the typed rules fill enough rows the row lands in [MIN_CHIPS]..[MAX_CHIPS].
 *
 * Pure function: no clock, no I/O and no Android state, so the keyboard and the unit tests feed
 * exactly the same inputs and get exactly the same chips.
 */
internal object AssociativeSuggestionWiring {

    /** Hard ceiling for the follow-up row; the strip shows real candidates next to it. */
    const val MAX_CHIPS = 5

    /** 二.5 promises 3–5 typed follow-ups whenever the rules have that many rows. */
    const val MIN_CHIPS = 3

    /** Bigram predictions keep at most this many rows; the typed suggestions own the rest. */
    const val PREDICTION_SLOTS = 2

    /** Anchors that are not letters but still carry a type (`=` -> formula snippets). */
    private val OPERATOR_ANCHORS = setOf("=", "+", "-", "×", "÷")

    /**
     * Last-resort closers so a word whose POS is still unknown (jieba table not warmed yet) still
     * gets the promised 3–5 row instead of two separators. All of them are ordinary sentence
     * endings, never a new type of chip.
     */
    private val CLOSERS = listOf("？", "！", "：", "、", "～")

    /**
     * @param previousWord the word just committed; blank or punctuation-only anchors yield nothing
     * @param predictions bigram next-word rows already computed by the keyboard, best first
     * @param pos jieba table; [JiebaPos.EMPTY] falls back to the closed classes in [AssociativeSuggestion]
     * @param enabled the `nine_key_associative_suggestions` preference; off leaves only predictions
     * @param limit requested row count, clamped to `0..`[MAX_CHIPS]
     */
    fun chips(
        previousWord: String,
        predictions: List<String> = emptyList(),
        pos: JiebaPos = JiebaPos.EMPTY,
        enabled: Boolean = true,
        limit: Int = MAX_CHIPS,
    ): List<String> {
        if (!enabled) return emptyList()
        val cap = limit.coerceIn(0, MAX_CHIPS)
        if (cap == 0) return emptyList()
        val word = previousWord.trim()
        if (word.isEmpty()) return emptyList()
        // Committing a punctuation/emoji chip must not chain into another row of punctuation.
        if (word.none { it.isLetterOrDigit() } && word !in OPERATOR_ANCHORS) return emptyList()

        val out = ArrayList<String>(cap)
        val seen = HashSet<String>(cap * 2)
        val predictionSlots = minOf(PREDICTION_SLOTS, cap)
        for (index in predictions.indices) {
            if (out.size >= predictionSlots) break
            offer(out, seen, predictions[index], cap)
        }
        for (suggestion in AssociativeSuggestion.suggest(word, pos, cap)) {
            if (out.size >= cap) break
            offer(out, seen, suggestion.text, cap)
        }
        // 二.5 promises 3–5 follow-ups: top up with plain sentence closers when the typed rules
        // could only produce one or two rows (typically an unknown POS before the table warms).
        val floor = minOf(MIN_CHIPS, cap)
        for (closer in CLOSERS) {
            if (out.size >= floor) break
            offer(out, seen, closer, cap)
        }
        return out
    }

    private fun offer(into: MutableList<String>, seen: MutableSet<String>, raw: String, cap: Int) {
        if (into.size >= cap) return
        val text = raw.trim()
        if (text.isEmpty()) return
        if (seen.add(text)) into += text
    }
}
