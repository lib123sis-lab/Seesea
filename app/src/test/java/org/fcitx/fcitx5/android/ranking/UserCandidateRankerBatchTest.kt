/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ranking

import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * 257/258 regression guards for the R1 write batching and the code -> rows inverted index.
 *
 * The timing bound is intentionally "eventually" rather than exact-scheduler: on a loaded CI
 * machine a 500 ms delayed write may take a little longer, but it must never turn into one write
 * per record.
 */
class UserCandidateRankerBatchTest {

    private class CountingStorage : UserCandidateRanker.Storage {
        @Volatile
        var content: String? = null
        val writes = AtomicInteger(0)

        override fun read(): String? = content

        override fun write(content: String) {
            this.content = content
            writes.incrementAndGet()
        }
    }

    private fun awaitWrites(storage: CountingStorage, atLeast: Int, timeoutMs: Long = 3_000L): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (storage.writes.get() >= atLeast) return true
            Thread.sleep(20)
        }
        return storage.writes.get() >= atLeast
    }

    @Test
    fun burstOfSelectionsIsCoalescedIntoOneWrite() {
        val storage = CountingStorage()
        val ranker = UserCandidateRanker(storage, clock = { 1_000L })
        repeat(3) { ranker.record("你好", "nihao", Kind.SELECT) }
        assertTrue("expected the 500ms batch window, got ${storage.writes.get()} writes",
            awaitWrites(storage, 1))
        // Let the scheduled task (if any) finish; it must not write a second time.
        Thread.sleep(700)
        assertEquals(1, storage.writes.get())
        assertTrue(storage.content.orEmpty().contains("你好"))
    }

    @Test
    fun twentyRecordsFlushWithoutWaitingForTheWindow() {
        val storage = CountingStorage()
        val ranker = UserCandidateRanker(storage, clock = { 1_000L })
        repeat(UserCandidateRanker.WRITE_BATCH_SIZE) { i ->
            ranker.record("词$i", "ci$i", Kind.SELECT)
        }
        assertTrue("expected an immediate batch flush", awaitWrites(storage, 1, 1_500L))
        assertTrue(storage.content.orEmpty().contains("词0"))
    }

    @Test
    fun flushAlwaysPersistsPendingRows() {
        val storage = CountingStorage()
        val ranker = UserCandidateRanker(storage, clock = { 1_000L })
        ranker.record("你好", "nihao", Kind.SELECT)
        ranker.flush()
        assertEquals(1, storage.writes.get())
        assertTrue(storage.content.orEmpty().contains("nihao"))
    }

    @Test
    fun invertedIndexKeepsPrefixFamilyBoosts() {
        val storage = CountingStorage()
        val ranker = UserCandidateRanker(storage, clock = { 1_000L })
        ranker.record("你好", "nihao", Kind.SELECT)

        // 258: stored code "nihao" must still boost prefixes and extensions of the query code.
        assertTrue(ranker.boost("你好", "ni", 1_000L) > 0.0)
        assertTrue(ranker.boost("你好", "n", 1_000L) > 0.0)
        assertTrue(ranker.boost("你好", "nih", 1_000L) > 0.0)
        assertTrue(ranker.boost("你好", "nihaox", 1_000L) > 0.0)
        assertEquals(0.0, ranker.boost("你好", "hao", 1_000L), 1e-9)
    }

    @Test
    fun reorderUsesTheSameBoostAsBoost() {
        val storage = CountingStorage()
        val ranker = UserCandidateRanker(storage, clock = { 1_000L })
        ranker.record("你", "ni", Kind.SELECT)
        val reordered = ranker.reorder(listOf("他", "你"), "ni")
        assertEquals(listOf("你", "他"), reordered)
    }
}
