package org.fcitx.fcitx5.android.ranking

import org.fcitx.fcitx5.android.data.ranking.LearningMemory
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class NineKeyLearningPreloadTest {
    @Test
    fun coldStoresDoNotBecomeReadyUntilBothLoadsFinish() {
        val usageStarted = CountDownLatch(1)
        val releaseUsage = CountDownLatch(1)
        val personalStarted = CountDownLatch(1)
        val releasePersonal = CountDownLatch(1)
        val done = CountDownLatch(1)
        val usage = object : UserCandidateRanker.Storage {
            override fun read(): String {
                usageStarted.countDown()
                check(releaseUsage.await(3, TimeUnit.SECONDS))
                return "64\t你好\t1.0\t1000\n"
            }
            override fun write(content: String) = Unit
        }
        val personal = object : LearningMemory.Storage {
            override fun read(): String {
                personalStarted.countDown()
                check(releasePersonal.await(3, TimeUnit.SECONDS))
                return "pkg\t你好\t1.0\t1000\n"
            }
            override fun write(content: String) = Unit
        }
        val skips = object : UserCandidateRanker.Storage {
            override fun read() = "64\t你好\t5\t1000\n"
            override fun write(content: String) = Unit
        }
        val ranker = UserCandidateRanker(usage, clock = { 1000L }, skipStorage = skips)
        ranker.attachMemory(LearningMemory(personal, clock = { 1000L }))
        ranker.setCurrentPackage("pkg")
        try {
            assertFalse(ranker.isReadyForNineKey())
            ranker.preloadForNineKey { done.countDown() }
            assertTrue(usageStarted.await(2, TimeUnit.SECONDS))
            assertFalse(ranker.isReadyForNineKey())
            releaseUsage.countDown()
            assertTrue(personalStarted.await(2, TimeUnit.SECONDS))
            assertFalse(ranker.isReadyForNineKey())
            assertEquals(1L, done.count)
            releasePersonal.countDown()
            assertTrue(done.await(2, TimeUnit.SECONDS))
            assertTrue(ranker.isReadyForNineKey())
            assertEquals(listOf("你好"), ranker.wordsForCode("64"))
            assertTrue(ranker.boost("你好", "64", 1000L) > 0.6)
            assertEquals(-0.3, ranker.skipPenalty("64", "你好"), 1e-9)
        } finally {
            releaseUsage.countDown()
            releasePersonal.countDown()
        }
    }
}
