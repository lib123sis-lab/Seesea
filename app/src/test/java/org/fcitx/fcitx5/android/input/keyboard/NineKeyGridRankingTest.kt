// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.input.candidates.CommonReadings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NineKeyGridRankingTest {
    private val readings = CommonReadings.build(sequenceOf("上海\tshang hai", "上海虹桥\tshang hai hong qiao"))
    private val words = listOf("上海虹桥", "山", "上")
    private fun grid(allowPrefixes: Boolean, hidden: Set<String> = emptySet()) =
        NineKeyGridRanking(readings, { null }, { hidden }).arrange(
            buffer = "74264447",
            rankedPublished = words,
            common = CommonReadings.Matches(emptyList(), listOf("上海虹桥"), emptyList()),
            prefixes = emptyList(),
            shortcutWords = mutableSetOf("上海虹桥"),
            previousLeader = null,
            wholeLeader = null,
            pickedInitials = null,
            eligible = NineKeyGridRanking.Eligibility(
                retainMixed = false,
                supplementGrid = false,
                longPairs = false,
                mixedPrefixes = allowPrefixes,
            ),
        )

    @Test fun exactPartialSpansAreNotDuplicateWords() {
        val result = grid(true)
        assertEquals(listOf("上海虹桥", "上", "上海", "山"), result.presentation)
        assertEquals(listOf("447", "47"), result.verifiedPrefixes.map { it.remainingDigits })
    }

    @Test fun lockOrHiddenWordCannotIntroduceAnUnwantedPair() {
        assertEquals(words, grid(false).presentation)
        val filtered = grid(true, setOf("上海"))
        assertTrue("上海" !in filtered.presentation)
        assertEquals(listOf("上"), filtered.verifiedPrefixes.map { it.word })
    }
}
