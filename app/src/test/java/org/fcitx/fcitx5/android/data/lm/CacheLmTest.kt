/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.lm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.log10

/**
 * Session-local adaptive cache: hits must add a small, bounded bonus; misses and evictions must be
 * exactly neutral so a fresh cache is indistinguishable from the pre-cache decoder.
 */
class CacheLmTest {

    @Test
    fun committedPairAddsASmallPositiveBonus() {
        val cache = CacheLm()
        cache.noteCommitted(listOf("我", "要", "去"))
        // First observation => count 1 => 0.15 * log10(2).
        assertEquals(CacheLm.PAIR_WEIGHT * log10(2.0), cache.bonus("我", "要"), 1e-9)
        assertTrue(cache.bonus("我", "要") > 0.0)
        // The bonus stays in "near-tie" territory: a single commit is worth ~0.045.
        assertTrue(cache.bonus("我", "要") < 0.1)
    }

    @Test
    fun unknownPairIsNeutral() {
        val cache = CacheLm()
        assertEquals(0.0, cache.bonus("未", "見"), 0.0)
        assertEquals(0, cache.pairCount("未", "見"))
        assertEquals(0.0, cache.bonus("", "要"), 0.0)
        assertEquals(0, cache.unigramSize)
        assertEquals(0, cache.bigramSize)
    }

    @Test
    fun repeatedCommitsGrowLogarithmically() {
        val cache = CacheLm()
        repeat(3) { cache.noteCommitted(listOf("我", "要")) }
        assertEquals(3, cache.pairCount("我", "要"))
        assertEquals(CacheLm.PAIR_WEIGHT * log10(4.0), cache.bonus("我", "要"), 1e-9)
        // Sub-linear: three commits are worth far less than three times one commit.
        assertTrue(cache.bonus("我", "要") < 3 * CacheLm.PAIR_WEIGHT * log10(2.0))
    }

    @Test
    fun sentenceBoundaryStillCountsAsATransition() {
        val cache = CacheLm()
        cache.noteCommitted(listOf("我", "要"))
        cache.noteCommitted(listOf("去", "了"))
        // 要 -> 去 crosses the two commits; a user who ends a sentence with 要 and starts with 去
        // is exactly the signal the cache should keep.
        assertEquals(1, cache.pairCount("要", "去"))
        assertTrue(cache.bonus("要", "去") > 0.0)
    }

    @Test
    fun bigramCacheEvictsTheLeastRecentlyUsedPair() {
        val cache = CacheLm(bigramCapacity = 8)
        for (index in 0 until 8) cache.noteCommitted(listOf("a", "b$index"))
        assertEquals(8, cache.bigramSize)
        // One more distinct pair pushes the oldest out; the newest is still there.
        cache.noteCommitted(listOf("a", "b8"))
        assertEquals(8, cache.bigramSize)
        assertEquals(0, cache.pairCount("a", "b0"))
        assertEquals(1, cache.pairCount("a", "b8"))
    }

    @Test
    fun unigramCacheEvictsTheLeastRecentlyUsedWord() {
        val cache = CacheLm(unigramCapacity = 8)
        for (index in 0 until 8) cache.noteCommitted(listOf("w$index"))
        assertEquals(8, cache.unigramSize)
        cache.noteCommitted(listOf("w8"))
        assertEquals(8, cache.unigramSize)
        assertEquals(0, cache.wordCount("w0"))
        assertEquals(1, cache.wordCount("w8"))
    }

    @Test
    fun countersSaturateAtTheCapSoTheBonusStaysBounded() {
        val cache = CacheLm()
        repeat(5000) { cache.noteCommitted(listOf("常")) }
        assertEquals(CacheLm.MAX_COUNT, cache.wordCount("常"))
        val bonus = cache.unigramBonus("常")
        assertTrue(bonus > 0.0)
        assertTrue(bonus <= CacheLm.WORD_WEIGHT * log10(1.0 + CacheLm.MAX_COUNT) + 1e-9)
    }

    @Test
    fun clearDropsEveryObservation() {
        val cache = CacheLm()
        cache.noteCommitted(listOf("我", "要", "去"))
        assertTrue(cache.unigramSize > 0)
        assertTrue(cache.bigramSize > 0)
        cache.clear()
        assertEquals(0, cache.unigramSize)
        assertEquals(0, cache.bigramSize)
        assertEquals(0.0, cache.bonus("我", "要"), 0.0)
        assertEquals(0, cache.wordCount("要"))
    }

    @Test
    fun emptyWordsAreIgnored() {
        val cache = CacheLm()
        cache.noteCommitted(listOf(" ", "", "\t"))
        cache.noteCommitted(emptyList())
        assertEquals(0, cache.unigramSize)
        assertEquals(0, cache.bigramSize)
    }

    @Test
    fun concurrentCommitsAndReadsAreSafe() {
        val cache = CacheLm()
        val threads = 8
        val perThread = 200
        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        val futures = (0 until threads).map {
            pool.submit {
                start.await()
                repeat(perThread) {
                    cache.noteCommitted(listOf("我", "要", "去"))
                    cache.bonus("我", "去")
                }
            }
        }
        start.countDown()
        futures.forEach { it.get(10, TimeUnit.SECONDS) }
        pool.shutdown()
        assertEquals(threads * perThread, cache.pairCount("我", "要"))
        assertTrue(cache.unigramSize <= CacheLm.DEFAULT_UNIGRAM_CAPACITY)
        assertTrue(cache.bigramSize <= CacheLm.DEFAULT_BIGRAM_CAPACITY)
    }

    @Test
    fun defaultCapacitiesMatchTheContract() {
        assertEquals(4096, CacheLm.DEFAULT_UNIGRAM_CAPACITY)
        assertEquals(8192, CacheLm.DEFAULT_BIGRAM_CAPACITY)
        val cache = CacheLm()
        assertEquals(0, cache.unigramSize)
        assertEquals(0, cache.bigramSize)
    }
}
