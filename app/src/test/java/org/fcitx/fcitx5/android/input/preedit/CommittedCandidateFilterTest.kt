package org.fcitx.fcitx5.android.input.preedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CommittedCandidateFilterTest {
    @Test
    fun committedWordIsConsumedExactlyOnce() {
        CommittedCandidateFilter.clear()
        CommittedCandidateFilter.record("星期五", 1_000L)
        assertEquals("星期五", CommittedCandidateFilter.consume(1_001L))
        assertNull(CommittedCandidateFilter.consume(1_002L))
    }

    @Test
    fun committedWordExpiresOutsideWindow() {
        CommittedCandidateFilter.clear()
        CommittedCandidateFilter.record("星期五", 1_000L)
        assertNull(CommittedCandidateFilter.consume(3_000L))
    }

    @Test
    fun blankCommitDoesNotFilter() {
        CommittedCandidateFilter.clear()
        CommittedCandidateFilter.record("   ", 1_000L)
        assertNull(CommittedCandidateFilter.consume(1_001L))
    }
}
