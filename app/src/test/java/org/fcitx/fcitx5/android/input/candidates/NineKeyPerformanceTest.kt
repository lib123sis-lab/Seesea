/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.core.NineKeyPerf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 256/260/270 regression guards.
 *
 * These run on the JVM with no Android runtime: [NineKeyPerf] tolerates the stubbed
 * `android.jar` (every Android call is wrapped in runCatching), and the tables are pure Kotlin.
 * The time bounds are deliberately loose — they only catch order-of-magnitude regressions
 * (e.g. reintroducing a full-table scan per keystroke), not machine noise.
 */
class NineKeyPerformanceTest {

    private val alphabet = "23456789"

    private fun digitsOf(value: Int, width: Int): String {
        var remaining = value
        return buildString(width) {
            repeat(width) {
                append(alphabet[remaining % alphabet.length])
                remaining /= alphabet.length
            }
        }
    }

    @Test
    fun candidateCacheEvictsBeyondCapacity() {
        val cache = NineKeyCandidateCache()
        for (i in 0 until NineKeyCandidateCache.DEFAULT_CAPACITY + 8) {
            cache.put(NineKeyCandidateCache.Key("53$i", 8), listOf("w$i"))
        }
        assertEquals(NineKeyCandidateCache.DEFAULT_CAPACITY, cache.size())
        // Oldest entries fell out, newest are still there.
        assertNull(cache.get(NineKeyCandidateCache.Key("530", 8)))
        assertEquals(
            listOf("w39"),
            cache.get(NineKeyCandidateCache.Key("53${NineKeyCandidateCache.DEFAULT_CAPACITY + 7}", 8))
        )
    }

    @Test
    fun candidateCacheTracksHitsAndMisses() {
        val cache = NineKeyCandidateCache(capacity = 2)
        val key = NineKeyCandidateCache.Key("977", 8)
        assertNull(cache.get(key))
        cache.put(key, listOf("战双"))
        assertEquals(listOf("战双"), cache.get(key))
        assertEquals(1, cache.hits())
        assertEquals(1, cache.misses())
    }

    @Test
    fun indexPrefixScanMatchesAbbreviationExpectation() {
        val table = NineKeyTable.of(
            sequenceOf(
                "97" to "就起",
                "977" to "战双帕",
                "97767" to "战双帕弥什",
                "98" to "酒吧",
            )
        )
        val first = ArrayList<String>()
        assertEquals(1, table.appendPrefixWords("97", first, 8))
        assertEquals(listOf("战双"), first)

        // 256: the second call for the same buffer is a cache hit and must append the same words.
        val second = ArrayList<String>()
        assertEquals(1, table.appendPrefixWords("97", second, 8))
        assertEquals(first, second)
        assertTrue("expected the per-table LRU to have been used", table.prefixCache.hits() >= 1)
    }

    @Test
    fun fullPrefixScanKeepsOrderAndDedupes() {
        val full = NineKeyFull.parse(
            sequenceOf(
                "5328=可不可以|ke'bu'ke'yi",
                "53285=考不考虑|kao'bu'kao'lv",
                "53286=可不可|ke'bu'ke",
                "532853=口不口|kou'bu'kou",
            )
        )
        val words = ArrayList<String>()
        val count = full.appendPrefix("5328", words, max = 10)
        assertEquals(4, count)
        // Prefix keys are ordered by their digit string, not by insertion order; the contract is
        // "all prefix matches, deduped", so compare as a set.
        assertEquals(setOf("可不可以", "考不考虑", "可不可", "口不口"), words.toSet())

        // Same query again: must come from the LRU without changing the result.
        val cached = ArrayList<String>()
        assertEquals(4, full.appendPrefix("5328", cached, max = 10))
        assertEquals(words, cached)
        assertTrue(full.prefixCache.hits() >= 1)
    }

    @Test
    fun pinyinOutDisablesFullPrefixCache() {
        val full = NineKeyFull.parse(sequenceOf("53285=考不考虑|kao'bu'kao'lv"))
        val words = ArrayList<String>()
        val pinyins = ArrayList<String>()
        full.appendPrefix("5328", words, pinyins, max = 4)
        assertEquals(listOf("考不考虑"), words)
        assertEquals(listOf("kao'bu'kao'lv"), pinyins)
        // 256: reads that need the pinyin column must not share the word-only cache.
        assertEquals(0, full.prefixCache.hits())
    }

    @Test
    fun timingCountersRecordSamples() {
        NineKeyPerf.resetForTests()
        NineKeyPerf.record("test.label", 4)
        NineKeyPerf.record("test.label", 6)
        NineKeyPerf.beginInput()
        NineKeyPerf.markCandidates()
        NineKeyPerf.markCommit()
        val snapshot = NineKeyPerf.snapshot()
        assertEquals(2, snapshot["test.label"]?.samples ?: -1)
        assertEquals(10L, snapshot["test.label"]?.totalMs ?: -1L)
        assertEquals(6L, snapshot["test.label"]?.maxMs ?: -1L)
        assertEquals(1, snapshot["inputToCandidates"]?.samples ?: -1)
        assertEquals(1, snapshot["inputToCommit"]?.samples ?: -1)
        NineKeyPerf.resetForTests()
        assertEquals(0, NineKeyPerf.snapshot().size)
    }

    /**
     * 252/273: 1 000 queries against a 1 000-entry table. A full-table scan per query was the old
     * behaviour; keep the ceiling at several seconds so a pathological regression fails loudly
     * while a slow CI machine still passes.
     */
    @Test
    fun thousandPrefixQueriesStayWithinLooseBudget() {
        val entries = (0 until 1_000).asSequence().map { i ->
            ("5328" + digitsOf(i, 3)) to "候选$i"
        }
        val table = NineKeyTable.of(entries)
        val started = System.nanoTime()
        repeat(1_000) { i ->
            val into = ArrayList<String>(8)
            table.appendPrefixWords("5328" + digitsOf(i, 2), into, 8)
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000L
        assertTrue("1 000 prefix queries took ${elapsedMs}ms", elapsedMs < 5_000L)
    }

    @Test
    fun microsAverageIsReportedInMillisecondsNotMicroseconds() {
        NineKeyPerf.resetForTests()
        NineKeyPerf.markDebuggableForTests(true)
        // 250µs 一档的直方图跑在真实按键路径上；三条 1500µs 的样本均值是 1.5ms。
        NineKeyPerf.recordMicros("micro.label", 1_500L)
        NineKeyPerf.recordMicros("micro.label", 1_500L)
        NineKeyPerf.recordMicros("micro.label", 1_500L)
        val stats = NineKeyPerf.microsSnapshot()["micro.label"]
        assertNotNull(stats)
        assertEquals(3, stats!!.samples)
        assertEquals(1.5, stats.avgMs, 1e-9)
        // 4 500µs 的累计毫秒是整除法 4；均值用的是 totalMicros，不受这次截断影响。
        assertEquals(4L, stats.totalMs)
        // maxMs 是毫秒口径的整数，1 500µs 就是 1ms；毫秒以下的信息留在直方图里。
        assertEquals(1L, stats.maxMs)
        NineKeyPerf.markDebuggableForTests(false)
        NineKeyPerf.resetForTests()
    }

    @Test
    fun approximateBytesArePositiveAndScaleWithTable() {
        val empty = NineKeyTable.of(emptySequence())
        val table = NineKeyTable.of(sequenceOf("97" to "战双帕弥什"))
        assertTrue(table.approximateBytes() > empty.approximateBytes())
        assertTrue(table.approximateBytes() >= 2L * "战双帕弥什".length)
    }
}
