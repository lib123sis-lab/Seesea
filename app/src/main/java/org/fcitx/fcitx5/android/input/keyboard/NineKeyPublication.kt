// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars
import org.fcitx.fcitx5.android.input.candidates.CommonReadings
import org.fcitx.fcitx5.android.input.candidates.NineKeyPrefixChoices
import org.fcitx.fcitx5.android.input.ninekey.NineKeySegmentedCandidates.Chip

/** Resolve partial commits against the actual final leader, after personal ranking. */
internal data class NineKeyPublication(
    val words: List<String>, val chips: List<Chip>, val focusedTail: Boolean
) {
    data class Sources(
        val verified: List<Chip>, val prefixes: List<Chip>, val segments: List<Chip>,
        val longPairs: List<String>, val characters: List<String>, val personal: Set<String> = emptySet()
    )
    companion object {
        fun assemble(
            digits: String, words: List<String>, move: Pair<Int, Int>?, literal: String?,
            index: CommonReadings, allowInitials: Boolean, hidden: Set<String>, reserved: Set<String>,
            carried: String?, sources: Sources,
            charactersFor: (String) -> List<String>? = SingleSyllableChars::exactCharactersIfReady
        ): NineKeyPublication {
            val (verified, prefixes, segments, longPairs, characters) = sources
            val ranked = if (move == null) words else words.toMutableList().apply {
                add(move.second, removeAt(move.first))
            }
            val ordered = if (literal != null && ranked.size > 1 && ranked.first() == literal)
                ranked.drop(1) + literal else ranked
            val head = ordered.firstOrNull()
            val initials = if (allowInitials && head != null && head.length == digits.length &&
                (digits.length >= 5 || head == carried))
                NineKeyPrefixChoices.initialChips(digits, head, index, charactersFor)
                    .filterNot { it.word in hidden || it.word in reserved || it.word == carried }
            else emptyList()
            // A prefix tap supplies stronger evidence than another pronunciation of
            // the same digits. Only narrow an attested all-initial tail, never a fresh run.
            val spelling = if (initials.isNotEmpty() && head != null) index.initialsOf(head, digits) else null
            val focused = spelling != null && head == carried && initials.size >= 3
            val result = if (spelling == null) ordered else linkedSetOf<String>().apply {
                add(ordered.first())
                initials.filter { it.word.length > 1 }.forEach { add(it.word) }
                val matching = index.initialSelection(digits, spelling, hidden).toSet()
                if (!focused) ordered.filterTo(this) { it in matching }
                initials.forEach { add(it.word) }
                if (focused) {
                    val exact = index.exactWords(digits).toSet()
                    ordered.filterTo(this) { it in sources.personal || it in exact || it == literal }
                    // CSM also spells 传送门. Only show continuations that preserve
                    // the leading character chosen by the sentence decoder.
                    ordered.filterTo(this) { it in matching && it.firstOrNull() == head?.firstOrNull() }
                } else addAll(ordered)
            }.toList()
            val chips = buildList<Chip> {
                addAll(initials)
                for (chip in verified) if (none { it.word == chip.word }) add(chip)
                for (chip in prefixes) {
                    if (chip.word == carried || chip.word in longPairs && chip.word in reserved) continue
                    if (none { it.word == chip.word }) add(chip)
                }
                for (chip in segments) {
                    if (chip.word in reserved || chip.word in characters || prefixes.any { it.word == chip.word }) continue
                    if (none { it.word == chip.word }) add(chip)
                }
            }
            return NineKeyPublication(result, if (focused) chips.filter { it.word in result } else chips, focused)
        }
    }
}
