// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CandidateModelTest {

    @Test
    fun localCandidatesCarryStableIds() {
        val candidates = CandidateMapping.local(listOf("可不可以", "凌晨旧戏"))
        assertEquals(2, candidates.size)
        assertTrue(candidates.all { it.isLocal && it.payload is Candidate.Payload.Local })
        assertEquals("local-0-可不可以", (candidates[0].payload as Candidate.Payload.Local).id)
    }

    @Test
    fun engineCandidatesKeepNativeIndexes() {
        val candidates = CandidateMapping.engine(arrayOf("你好", "你号"), intArrayOf(0, 1))
        assertEquals(0, (candidates[0].payload as Candidate.Payload.Engine).index)
        assertEquals(1, (candidates[1].payload as Candidate.Payload.Engine).index)
    }

    @Test
    fun mergedKeepsLocalFirstAndDropsEngineDuplicates() {
        val merged = CandidateMapping.merged(
            listOf("可不可以"),
            arrayOf("可不可以", "凌晨旧戏"),
            intArrayOf(0, 1)
        )
        assertEquals(listOf("可不可以", "凌晨旧戏"), merged.map { it.text })
        assertEquals(listOf(Candidate.Source.LOCAL, Candidate.Source.ENGINE), merged.map { it.source })
    }
}