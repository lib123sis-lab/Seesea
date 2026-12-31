// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.AdaptiveCorrection
import org.fcitx.fcitx5.android.input.candidates.CorrectionSearch

// Only a unique full spelling with a single interior gap can precede the native page.
// Keep fuzzy substitutions, initials, place-name alternatives and unfinished tails in rank order.
internal fun previewOmission(code: String, hits: List<AdaptiveCorrection.Hit>): String? {
    val hit = hits.singleOrNull() ?: return null
    if (!hit.strong || hit.abbreviated || hit.contextBackup || hit.missingCityOnset ||
        hit.edits != 2 || hit.substitutions.isNotEmpty() || hit.word.length < 4 ||
        code.length !in 8..40 || hit.target.startsWith(code) ||
        CorrectionSearch.missingPair(code, hit.target) !in 1 until code.length) return null
    return hit.word
}

internal const val PENDING_WORD_INDEX = Int.MIN_VALUE + 65
internal fun isPendingWordIndex(index: Int) = index in PENDING_WORD_INDEX..(PENDING_WORD_INDEX + 2)

/** A pending page is bound to typed letters, never to the previous native indices. */
internal class PendingWordPage(val code: String, val words: List<String>, private val key: Long = 0L) {
    fun current(epoch: Long) = key == epoch

    init {
        require(code.isNotEmpty() && words.size in 1..3)
    }

    val indices = IntArray(words.size) { PENDING_WORD_INDEX + it }

    fun accepts(
        index: Int, word: String, currentCode: String, eligible: List<String>,
        displayed: Array<String>, tickets: IntArray,
    ): Boolean = isPendingWordIndex(index) && words.getOrNull(index - PENDING_WORD_INDEX) == word &&
        code == currentCode && words == eligible && displayed.asList() == words && indices.contentEquals(tickets)
}
