// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.ranking

import org.fcitx.fcitx5.android.data.ranking.LearnedWordIndex.Key
import org.fcitx.fcitx5.android.data.ranking.LearnedWordIndex.Row
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.ln

class LearnedCandidateScoringTest {
    private val day = 86_400_000L
    private val now = 45 * day
    private val index = LearnedWordIndex()

    @Test fun batchesAggregateRelatedCodesOnlyAndSnapshotMutableRows() {
        val row = Row(1.0, now)
        index.addRowLocked(Key("n", "A"), row)
        index.addRowLocked(Key("nihao", "A"), Row(2.0, now - 30 * day))
        index.addRowLocked(Key("xi", "A"), Row(100.0, now))
        index.addRowLocked(Key("ni", "B"), Row(1.0, now))
        index.addRowLocked(Key("ni", "C"), Row(100.0, now))
        val batch = LearnedCandidateScoring.Batch(listOf("A", "B", "A", "C", "D"), now)
        batch.collect(index, "ni")
        row.count = 25.0
        val expected = 1.2 * ln(3.0) + 0.6
        assertArrayEquals(doubleArrayOf(expected, 0.6, expected, 2.0, 0.0), batch.boosts(), 1e-12)
    }

    @Test fun activeDayAndDecayBoundaryArePreserved() {
        assertEquals(6.0, LearnedCandidateScoring.effectiveCount(Row(6.0, now - day + 1), now), 0.0)
        assertEquals(3.0, LearnedCandidateScoring.effectiveCount(Row(6.0, now - 30 * day), now), 0.0)
        assertEquals(6.0, LearnedCandidateScoring.effectiveCount(Row(6.0, now + day), now), 0.0)
    }

    @Test fun tiesKeepEngineOrderAndInvalidBaseScoresUseTiers() {
        val words = listOf("A", "B", "C")
        val boosts = doubleArrayOf(0.25, 0.49, 0.5)
        assertEquals(listOf("C", "A", "B"), LearnedCandidateScoring.order(words, boosts, emptyList()))
        assertEquals(listOf("C", "B", "A"), LearnedCandidateScoring.order(words, boosts, List(3) { 0.0 }))
    }

    @Test fun oneTapReservesAVisibleSlotAndTwoTapsLeadWithoutRevivingDroppedCandidates() {
        fun tap(word: String, count: Int, at: Long = now) {
            index.addRowLocked(Key("ni", word), Row(5.0, now, count).apply { lastTapMs = at })
        }
        tap("visible", 1)
        tap("leader", 2)
        tap("excluded", 3)
        tap("expired", 2, now - 31 * day)
        tap("automatic", 0)
        val slots = requireNotNull(LearnedCandidateScoring.selectionSlots(
            index.keysFor("ni")!!, index.rows, now
        ) { it != "excluded" })
        val current = listOf("default", "peer", "visible")
        assertEquals(listOf("default", "visible", "peer"), slots.order(current))
        assertEquals(listOf("leader", "visible", "default", "peer"), slots.order(current, current + "leader"))
    }
}
