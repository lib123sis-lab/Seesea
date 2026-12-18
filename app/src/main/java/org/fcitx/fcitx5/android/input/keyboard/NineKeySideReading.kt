// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.input.candidates.NineKeyInitialsFilter
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules

/** A side-column choice covers a prefix. Never discard the unselected digits. */
internal data class NineKeySideReading(
    val digits: String,
    val parts: List<String>,
    val index: Int,
    val choice: String,
) {
    val syllables = parts.take(index) + choice
    val consumed = NineKeyCandidateRules.encodeDigits(syllables.joinToString(""))
    val remaining = digits.drop(consumed.length)
    val preview = (syllables + remaining).joinToString(" ").trimEnd()

    fun validFor(buffer: String): Boolean =
        digits == buffer && index in parts.indices && choice.isNotEmpty() &&
            choice.all { it in 'a'..'z' } && consumed.isNotEmpty() && digits.startsWith(consumed) &&
            NineKeyCandidateRules.encodeDigits(parts[index]).startsWith(NineKeyCandidateRules.encodeDigits(choice))

    // Retain only an explicitly selected prefix. Never carry it into a new composition.
    fun resized(buffer: String): NineKeySideReading? =
        if (buffer.startsWith(consumed) && (buffer.startsWith(digits) || digits.startsWith(buffer)))
            copy(digits = buffer) else null

    /** A delete inside a later syllable invalidates only that syllable. */
    fun afterBackspace(buffer: String): NineKeySideReading? {
        if (buffer.isEmpty() || !digits.startsWith(buffer) || !validFor(digits)) return null
        resized(buffer)?.let { return it }
        for (position in index - 1 downTo 0) {
            val prefix = NineKeySideReading(buffer, syllables, position, syllables[position])
            if (prefix.validFor(buffer)) return prefix
        }
        return null
    }

    fun completions(rows: List<Pair<String, String>>, hidden: Set<String>): List<String> {
        if (remaining.isEmpty()) return emptyList()
        return rows.asSequence().filter { (word, reading) ->
            word !in hidden && word.length > syllables.size &&
                NineKeyInitialsFilter.matchesSegmentation(reading, syllables) &&
                NineKeyCandidateRules.encodeDigits(reading.filter { it in 'a'..'z' }) == digits
        }.map { it.first }.distinct().take(8).toList()
    }

    companion object {
        /** Only verified pronunciations may survive an explicit multi-syllable choice. */
        fun matchingWords(
            syllables: List<String>,
            candidates: List<String>,
            readings: Map<String, String>,
            common: List<String>,
            hidden: Set<String>,
            reading: (String) -> String?,
        ): List<String> {
            val exact = linkedSetOf<String>()
            val longer = linkedSetOf<String>()
            for (word in common + candidates + readings.keys) {
                if (word in hidden) continue
                val actual = readings[word] ?: reading(word)
                if (NineKeyInitialsFilter.matchesExactSegmentation(actual, syllables)) exact.add(word)
                else if (NineKeyInitialsFilter.matchesSegmentation(actual, syllables)) longer.add(word)
            }
            return exact.toList() + longer.take(16)
        }
    }
}
