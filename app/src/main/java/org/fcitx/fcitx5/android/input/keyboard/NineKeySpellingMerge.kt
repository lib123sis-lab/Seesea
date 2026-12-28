// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.input.candidates.CommonReadings.Matches
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules

/** Nine-key spelling evidence is local to this pass. Keep the original exact readings for commit rules. */
internal object NineKeySpellingMerge {
    fun withFamiliarInitials(matches: Matches, familiar: List<String>): Matches =
        if (familiar.isEmpty()) matches else matches.copy(
            abbreviated = (familiar + matches.abbreviated).distinct(),
            priorityInitials = (familiar + matches.priorityInitials).distinct(),
        )

    fun merge(
        buffer: String,
        words: List<String>,
        matches: Matches,
        learnedLeader: String?,
        wholeLeader: String?,
        fullReading: (String) -> String?,
    ): List<String> {
        // A full first syllable plus initials can outrank a chain of single-letter guesses.
        val preferMixed = buffer.length >= 5 && wholeLeader == null &&
            matches.abbreviated.singleOrNull()?.length?.let { it < buffer.length } == true &&
            words.firstOrNull()?.length?.let { it >= buffer.length } == true
        if (buffer.length < 5 || matches.exact.isEmpty()) {
            return matches.merge(words, protectFirst = learnedLeader != null, preferMixed = preferMixed)
        }
        // Only the first four short continuations get the same protection as exact matches.
        val completions = words.asSequence().filter { word ->
            word !in matches.exact && matches.exact.any { word.startsWith(it) && word.length <= it.length + 2 }
        }.take(4).toList()
        val spellingWords = words.filterNot { word ->
            word != learnedLeader && word.length >= buffer.length && word !in matches.exact &&
                word !in completions && word.all { it in '\u4e00'..'\u9fff' } &&
                fullReading(word)?.let { NineKeyCandidateRules.encodeDigits(it).startsWith(buffer) } != true
        }
        val ranked = if (completions.isEmpty()) matches else matches.copy(exact = matches.exact + completions)
        return ranked.merge(spellingWords, protectFirst = learnedLeader != null, preferMixed = preferMixed)
    }
}
