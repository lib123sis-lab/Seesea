/*
 * Copyright (C) 2025 Penguin IME
 *
 * This file is part of Fcitx5 for Android.
 *
 * Fcitx5 for Android is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Fcitx5 for Android is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Fcitx5 for Android.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.fcitx.fcitx5.android.data.lm

/**
 * m05416: coherence of a multi-character candidate under the packaged word bigram table.
 *
 * The table is word-level, but every single character was added to its vocabulary when the
 * asset was built, so adjacent characters inside a candidate (行|吧, 理|解) resolve through the
 * same edges a word-level decoder would use. We normalise known log probabilities to the
 * ranker's 0–1 range and average over all adjacent pairs. Unknown pairs contribute no bonus,
 * so one familiar pair cannot make an otherwise unsupported sentence strongly coherent.
 */
internal object CharBigramScorer {

    // Only observed whole-word transitions may break a close reading tie.
    fun contextBonus(previous: String, word: String, table: LmScores? = WordBigramProvider.get()): Double {
        if (table == null || previous.length !in 1..6 || word.length !in 2..6 ||
            previous.any { it !in '一'..'鿿' } || word.any { it !in '一'..'鿿' }) return 0.0
        val log = table.bigram(previous, word).toDouble()
        return if (log.isFinite() && log < 0) 0.10 * (1.0 + log / 3.0).coerceIn(0.0, 1.0) else 0.0
    }

    private const val MIN_LENGTH = 2
    private const val WORST_LOG_PROBABILITY = -6.0

    /** Adjacent unchanged characters do not support a substitution elsewhere in the sentence. */
    fun supportsChangedPair(anchor: String, alternative: String): Boolean {
        if (anchor.length != alternative.length) return true
        val table = WordBigramProvider.get()?.takeIf { it.isLoaded } ?: return true
        return (0 until alternative.lastIndex).any { position ->
            val first = alternative[position]
            val second = alternative[position + 1]
            (first != anchor[position] || second != anchor[position + 1]) &&
                table.bigram(first.toString(), second.toString()) < 0f
        }
    }

    /** The strength of known transitions, from 0.0 (no evidence) to 1.0 (strong evidence). */
    fun coherence(text: String): Double {
        if (text.length < MIN_LENGTH) return 0.0
        val table = WordBigramProvider.get()?.takeIf { it.isLoaded } ?: return 0.0
        val pairCount = text.length - 1
        var sum = 0.0
        for (i in 0 until pairCount) {
            val previous = text[i].toString()
            val next = text[i + 1].toString()
            val logProbability = table.bigram(previous, next).toDouble()
            // WordBigram reserves 0 for an unknown transition.
            if (logProbability < 0.0) {
                sum += 1.0 - (logProbability / WORST_LOG_PROBABILITY).coerceAtMost(1.0)
            }
        }
        return sum / pairCount
    }
}
