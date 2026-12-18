// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.input.candidates.CommonReadings
import org.fcitx.fcitx5.android.input.candidates.NineKeyInitialsFilter
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars

internal object NineKeySideWords {
    fun composeReading(parts: List<String>): List<String> {
        if (parts.isEmpty()) return emptyList()
        val head = StringBuilder()
        for (part in parts.dropLast(1)) {
            head.append(SingleSyllableChars.exactCharactersIfReady(part)?.firstOrNull() ?: return emptyList())
        }
        return SingleSyllableChars.exactCharactersIfReady(parts.last()).orEmpty().take(8).map { head.toString() + it }
    }

    fun resolve(selection: NineKeySideReading, common: CommonReadings): MutableSet<String> {
        val code = selection.consumed
        val words = linkedSetOf<String>()
        if (selection.syllables.size == 1) {
            words.addAll(SingleSyllableChars.exactCharactersIfReady(selection.choice).orEmpty())
        } else {
            val spelling = selection.syllables.joinToString(" ")
            for (word in common.exactWords(code)) {
                if (common.readingOf(word, code) == spelling) words.add(word)
            }
            for ((word, reading) in NineKeyLexicon.current()?.full?.exactEntries(code).orEmpty()) {
                if (NineKeyInitialsFilter.matchesExactSegmentation(reading, selection.syllables)) words.add(word)
            }
            if (words.isEmpty()) words.addAll(composeReading(selection.syllables))
        }
        return words
    }
}
