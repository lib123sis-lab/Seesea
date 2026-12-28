// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.fcitx.fcitx5.android.input.candidates.NineKeyExactReading
import org.fcitx.fcitx5.android.input.candidates.NineKeyInitialsFilter

/** Filter one explicitly selected split, preserving the original order within each source. */
internal object NineKeyReadingSelection {
    class Characters(val exact: Set<String>?, val entries: List<String>, val hidden: Set<String>)

    fun filter(
        buffer: String,
        syllables: List<String>,
        candidates: List<String>,
        fullReading: (String) -> String?,
        primary: (String) -> String?,
        characters: (String) -> Characters,
    ): List<String> {
        val reading = syllables.firstOrNull()?.takeIf { it.isNotBlank() } ?: return candidates
        // A multi-syllable choice must never reintroduce characters from the first syllable.
        val table = if (NineKeyExactReading.eligible(buffer, reading, syllables.size, NineKeyCandidateRules::encodeDigits)) {
            characters(reading)
        } else null
        val matched = LinkedHashSet<String>()
        if (table != null) {
            for (word in table.entries) {
                if (word in table.hidden || word in matched) continue
                if (NineKeyExactReading.matchesCharacter(word, reading, table.exact, primary(word))) {
                    matched += word
                    if (matched.size == 8) break
                }
            }
        }
        val unknown = ArrayList<String>()
        for (word in candidates) {
            if (table != null && word.codePointCount(0, word.length) == 1) {
                if (NineKeyExactReading.matchesCharacter(word, reading, table.exact, primary(word))) matched += word
                continue
            }
            val spelling = fullReading(word)
            when {
                spelling == null -> if (matched.isEmpty()) unknown += word
                NineKeyInitialsFilter.matchesSegmentation(spelling, syllables) -> matched += word
            }
        }
        // Unindexed words are a last resort only when no spelling can be verified.
        return if (matched.isEmpty()) unknown else matched.toList()
    }
}
