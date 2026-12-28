// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.lm.LmScores
import org.fcitx.fcitx5.android.data.lm.WordBigram

/** Lives for one background query. Never scan all followers or load a model while typing. */
internal class CorrectionEvidence(previous: String, private val lm: LmScores?) {
    val tail = ReadingContext.tail(previous).takeLast(12)
    private val left = if (lm == null) null else (minOf(6, tail.length) downTo 2)
        .firstNotNullOfOrNull { n ->
            val suffix = tail.takeLast(n)
            suffix.takeIf { it.all { ch -> ch in '㐀'..'鿿' } &&
                lm.unigram(it).let { score -> score > WordBigram.UNKNOWN_UNIGRAM && score < 0f } }
        }

    // Require both a likely follower and a large gain over the word's background rate.
    // A missing edge is encoded as zero. It must not be mistaken for perfect confidence.
    private fun association(word: String): Float {
        if (lm == null || left == null) return 0f
        val pair = lm.bigram(left, word)
        if (pair >= 0f || pair < -1.5f) return 0f
        val prior = lm.unigram(word)
        if (prior <= WordBigram.UNKNOWN_UNIGRAM || prior >= 0f) return 0f
        return pair - prior
    }

    fun supportsLiteral(word: String) =
        ReadingContext.cueLength(word, tail) > 0 || association(word) >= 1.5f

    /** A single generic character can disambiguate homophones but cannot justify changing codes. */
    fun backupStrength(word: String): Int {
        val cue = ReadingContext.cueLength(word, tail)
        if (cue >= 2) return 30 + cue.coerceAtMost(6)
        val gain = association(word)
        return if (gain >= 2.5f) 20 + gain.toInt().coerceAtMost(6) else 0
    }
}
