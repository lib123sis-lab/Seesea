// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.ranking

import org.junit.Assert.*
import org.junit.Test

class RankingFeedbackTest {
    private class Store : UserCandidateRanker.Storage {
        var value: String? = null
        override fun read() = value
        override fun write(content: String) { value = content }
    }

    @Test fun survivesRestorationTwiceAndRestart() {
        val source = UserCandidateRanker(Store(), clock = { 123L })
        repeat(2) { source.record("星", "xing", UserCandidateRanker.Kind.SELECT) }
        repeat(4) { source.recordSkip("xing", "行") }
        val backup = source.backupSnapshot()
        val rows = requireNotNull(UserCandidateRanker.parseBackup(backup.usage))
        val feedback = RankingFeedback.parse(rows, backup.selections, backup.skips)
        val usage = Store()
        val skips = Store()
        val taps = Store()
        fun fresh() = UserCandidateRanker(usage, clock = { 456L }, skipStorage = skips, selectionStorage = taps)
        val target = fresh()
        repeat(2) { target.merge(rows); target.mergeFeedback(feedback) }
        target.flush()
        val loaded = fresh()
        assertEquals(2.0, loaded.entries().single().count, 0.0)
        assertEquals("星", loaded.confirmedSpelling("xing", listOf("行", "星")))
        assertEquals(4, loaded.skipCount("xing", "行"))
        assertEquals(backup.selections, loaded.backupSnapshot().selections)
    }

    @Test fun rejectsOrphanedOrInvalidFeedback() {
        for (taps in listOf("xing\t星\t2\t1\t1", "x\t行\t-1\t1\t1", "bad")) {
            assertTrue(runCatching { RankingFeedback.parse(emptyList(), taps, "") }.isFailure)
        }
    }

    @Test fun moreThanEightThousandEntriesSurvive() {
        val store = Store()
        val source = UserCandidateRanker(store)
        val rows = (1..10001).map { UserCandidateRanker.Entry("a$it", "词$it", 1.0, it.toLong()) }
        source.merge(rows)
        source.flush()
        val loaded = UserCandidateRanker(store)
        assertEquals(10001, loaded.entries().size)
        assertEquals(10001, UserCandidateRanker.parseBackup(loaded.exportTsv())?.size)
    }
}
