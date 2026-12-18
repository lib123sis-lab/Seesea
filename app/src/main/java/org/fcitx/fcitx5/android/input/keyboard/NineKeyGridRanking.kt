// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.fcitx.fcitx5.android.input.candidates.NineKeyChoicePolicy
import org.fcitx.fcitx5.android.input.candidates.NineKeyPrefixChoices
import org.fcitx.fcitx5.android.input.ninekey.NineKeySegmentedCandidates
import org.fcitx.fcitx5.android.input.candidates.CommonReadings

/** Assemble the expanded grid and its exact commit spans from one composition snapshot. */
internal class NineKeyGridRanking(
    private val commonIndex: CommonReadings,
    private val fullReading: (String) -> String?,
    private val hiddenWords: () -> Set<String>,
) {
    data class Result(
        val presentation: List<String>,
        val longPairs: List<String>,
        val verifiedPrefixes: List<NineKeySegmentedCandidates.Chip>,
        val unchangedGrid: Boolean,
    )

    data class Eligibility(
        val retainMixed: Boolean,
        val supplementGrid: Boolean,
        val longPairs: Boolean,
        val mixedPrefixes: Boolean,
    )

    fun arrange(
        buffer: String,
        rankedPublished: List<String>,
        common: CommonReadings.Matches,
        prefixes: List<NineKeySegmentedCandidates.Chip>,
        shortcutWords: MutableSet<String>,
        previousLeader: String?,
        wholeLeader: String?,
        pickedInitials: String?,
        eligible: Eligibility,
    ): Result {
        val retained = if (buffer.length >= 6 && eligible.retainMixed && wholeLeader == null) {
            NineKeyChoicePolicy.retainMixed(rankedPublished, common, buffer.length, previousLeader) { word ->
                fullReading(word)?.let { NineKeyCandidateRules.encodeDigits(it) } == buffer
            }
        } else rankedPublished
        if (retained !== rankedPublished) shortcutWords.addAll(common.abbreviated.filter { it in retained })
        val diverse = if (eligible.supplementGrid && buffer.length == 2) {
            commonIndex.diversifyShort(buffer, retained)
        } else retained
        val grid = if (eligible.supplementGrid) {
            val verified = commonIndex.priorityGrid(buffer, diverse)
            shortcutWords.addAll(verified)
            NineKeyChoicePolicy.reservePriorityGrid(diverse, verified, hiddenWords())
        } else diverse
        val longPairs = if (buffer.length == 7 && eligible.longPairs && common.priorityInitials.isEmpty()) {
            commonIndex.longHeadPairs(buffer, pickedInitials, hiddenWords())
        } else emptyList()
        val mixedLeader = grid.firstOrNull()?.takeIf {
            buffer.length >= 5 && eligible.mixedPrefixes && it in common.abbreviated
        }
        val verifiedPrefixes = if (mixedLeader == null) emptyList() else {
            val spelling = commonIndex.previewSpelling(mixedLeader, buffer)
            listOfNotNull(
                NineKeyPrefixChoices.mixedHead(buffer, mixedLeader, spelling),
                NineKeyPrefixChoices.mixedPair(buffer, mixedLeader, spelling, commonIndex)
            ).filter { it.word !in hiddenWords() && it.word !in shortcutWords }
        }
        val presentation = when {
            longPairs.isNotEmpty() && verifiedPrefixes.isEmpty() -> {
                val head = grid.firstOrNull()
                val protected = head != null && head !in longPairs &&
                    (head == wholeLeader || head in common.exact || head in common.abbreviated ||
                        fullReading(head)?.let { NineKeyCandidateRules.encodeDigits(it) } == buffer)
                shortcutWords.addAll(longPairs)
                NineKeyChoicePolicy.reserveLongPairs(grid, longPairs, protected)
            }
            verifiedPrefixes.isNotEmpty() -> grid.toMutableList().apply {
                verifiedPrefixes.forEachIndexed { index, chip ->
                    remove(chip.word)
                    add(index + 1, chip.word)
                }
            }
            mixedLeader != null && buffer.length >= 7 -> {
                val choice = prefixes.firstOrNull { it.word.length == 1 && it.word in grid }?.word
                if (choice == null || grid.indexOf(choice) <= 1) grid else
                    grid.toMutableList().apply { remove(choice); add(1, choice) }
            }
            else -> grid
        }
        return Result(presentation, longPairs, verifiedPrefixes, grid === diverse)
    }
}
