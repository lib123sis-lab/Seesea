/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.lexicon.ninekey.NineKeyAllIndex

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class NineKeyAllConcurrencyTest {
    private val index = NineKeyAllIndex.parse(sequenceOf(
        NineKeyAllIndex.HEADER,
        "bucket=22 offset=0 length=1 lines=1",
        "bucket=23 offset=1 length=1 lines=1",
        "bucket=24 offset=2 length=1 lines=1",
    ))!!
    private val lines = listOf("22=甲|乙", "23=丙|丁", "24=戊|己")
    private fun read(table: NineKeyAll, key: String): List<String> = mutableListOf<String>().also {
        table.appendPrefix(key, it, 8)
    }

    @Test fun coldUiProbeNeverLoadsAndTrimCannotInvalidatePinnedRead() {
        val calls = AtomicInteger()
        val source = object : NineKeyAllShardSource {
            override fun lines(offset: Long, length: Int): List<String> {
                calls.incrementAndGet()
                return listOf(lines[offset.toInt()])
            }
        }
        val table = NineKeyAll.forShards(index, source)
        assertNull(table.residentPrefix("22"))
        assertSame(NineKeyAll.EMPTY, table.residentPrefix("99"))
        assertEquals(0, calls.get())
        table.warmPrefix("22")
        val pinned = table.residentPrefix("22")!!
        table.trimMemory()
        assertNull(table.residentPrefix("22"))
        assertEquals(setOf("甲", "乙"), read(pinned, "22").toSet())
        assertEquals(1, calls.get())
    }

    @Test fun trimCannotBeUndoneByAnEarlierInFlightLoad() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1); val calls = AtomicInteger()
        val source = object : NineKeyAllShardSource {
            override fun lines(offset: Long, length: Int): List<String> {
                if (calls.incrementAndGet() == 1) {
                    entered.countDown(); check(release.await(5, TimeUnit.SECONDS))
                }
                return listOf(lines[offset.toInt()])
            }
        }
        val table = NineKeyAll.forShards(index, source)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val first = executor.submit<List<String>> { read(table, "22") }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            table.trimMemory()
            release.countDown()
            assertEquals(listOf("乙", "甲"), first.get(5, TimeUnit.SECONDS))
            assertTrue(table.residentBuckets().isEmpty())
            assertEquals(index.approximateBytes(), table.approximateBytes())
            assertEquals(listOf("乙", "甲"), read(table, "22"))
            assertEquals(2, calls.get())
            assertEquals(listOf("22"), table.residentBuckets())
        } finally {
            release.countDown(); executor.shutdownNow()
        }
    }

    @Test fun concurrentMissesShareOneResidentEntryAndAccurateBytes() {
        val entered = CountDownLatch(2); val release = CountDownLatch(1)
        val source = object : NineKeyAllShardSource {
            override fun lines(offset: Long, length: Int): List<String> {
                entered.countDown(); check(release.await(5, TimeUnit.SECONDS))
                return listOf(lines[offset.toInt()])
            }
        }
        val table = NineKeyAll.forShards(index, source)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val a = executor.submit<List<String>> { read(table, "22") }
            val b = executor.submit<List<String>> { read(table, "22") }
            assertTrue(entered.await(5, TimeUnit.SECONDS)); release.countDown()
            assertEquals(a.get(5, TimeUnit.SECONDS), b.get(5, TimeUnit.SECONDS))
            assertEquals(listOf("22"), table.residentBuckets())
            val bytes = NineKeyAll.parse(sequenceOf(lines[0])).approximateBytes()
            assertEquals(index.approximateBytes() + bytes, table.approximateBytes())
        } finally {
            release.countDown(); executor.shutdownNow()
        }
    }

    @Test fun slowMissDoesNotHoldLockAgainstHotBucket() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val source = object : NineKeyAllShardSource {
            override fun lines(offset: Long, length: Int): List<String> {
                if (offset == 0L) { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)) }
                return listOf(lines[offset.toInt()])
            }
        }
        val table = NineKeyAll.forShards(index, source)
        assertTrue(read(table, "23").isNotEmpty())
        val executor = Executors.newFixedThreadPool(2)
        try {
            val cold = executor.submit<List<String>> { read(table, "22") }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val hot = executor.submit<List<String>> { read(table, "23") }
            assertTrue(hot.get(2, TimeUnit.SECONDS).isNotEmpty())
            release.countDown()
            assertTrue(cold.get(5, TimeUnit.SECONDS).isNotEmpty())
        } finally {
            release.countDown(); executor.shutdownNow()
        }
    }

    @Test fun missingBucketDoesNotDegradeAndTrimDoesNotResetARealFailure() {
        val binaryIndex = NineKeyAllIndex.parse(sequenceOf(
            "#t9-all-idx v2", "file=t9-all.t9a", "bucket=22 offset=0 length=32 lines=1",
        ))!!
        val loads = AtomicInteger(); val fallbackLoads = AtomicInteger()
        val source = object : NineKeyAllBinaryShardSource {
            override fun bytes(offset: Long, length: Int): ByteArray {
                loads.incrementAndGet()
                return ByteArray(length)
            }
        }
        val table = NineKeyAll.forBinaryShards(binaryIndex, source) {
            fallbackLoads.incrementAndGet()
            NineKeyAll.parse(sequenceOf("22=甲", "23=丙"))
        }
        assertTrue(read(table, "23").isEmpty())
        assertEquals(0, loads.get()); assertEquals(0, fallbackLoads.get())
        assertEquals(listOf("甲"), read(table, "22"))
        assertEquals(1, loads.get()); assertEquals(1, fallbackLoads.get())
        table.trimMemory()
        assertEquals(listOf("丙"), read(table, "23"))
        assertEquals(1, loads.get()); assertEquals(2, fallbackLoads.get())
    }

    @Test fun concurrentReadsTrimsAndSnapshotsStayBounded() {
        val source = object : NineKeyAllShardSource {
            override fun lines(offset: Long, length: Int) = listOf(lines[offset.toInt()])
        }
        val table = NineKeyAll.forShards(index, source, capacity = 2, maxResidentBytes = 100_000)
        val executor = Executors.newFixedThreadPool(4)
        try {
            val tasks = (0..3).map { worker -> executor.submit {
                repeat(300) { i ->
                    if (worker == 3 && i % 5 == 0) table.trimMemory()
                    else assertEquals(2, read(table, listOf("22", "23", "24")[(i + worker) % 3]).size)
                    assertTrue(table.residentBuckets().size <= 2)
                    assertTrue(table.approximateBytes() >= index.approximateBytes())
                }
            } }
            tasks.forEach { it.get(15, TimeUnit.SECONDS) }
            val resident = table.residentBuckets()
            val expected = index.approximateBytes() + resident.sumOf { prefix ->
                val row = lines.first { it.startsWith(prefix) }
                NineKeyAll.parse(sequenceOf(row)).approximateBytes()
            }
            assertEquals(expected, table.approximateBytes())
        } finally { executor.shutdownNow() }
    }
}
