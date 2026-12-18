package org.fcitx.fcitx5.android.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class DebugBusTest {

    @Before
    fun reset() {
        DebugBus.clear()
    }

    @Test
    fun ringKeepsNewestEntries() {
        repeat(600) { DebugBus.record(DebugBus.Level.INFO, "t", "m$it") }
        assertEquals(512, DebugBus.size())
        val snapshot = DebugBus.snapshot()
        assertEquals(512, snapshot.size)
        assertEquals("m88", snapshot.first().message)
        assertEquals("m599", snapshot.last().message)
        assertEquals(88L, DebugBus.dropped())
    }

    @Test
    fun snapshotLimitReturnsTailInOrder() {
        repeat(10) { DebugBus.record(DebugBus.Level.DEBUG, "t", "m$it") }
        assertEquals(listOf("m5", "m6", "m7", "m8", "m9"), DebugBus.snapshot(5).map { it.message })
        assertEquals(0, DebugBus.snapshot(0).size)
    }

    @Test
    fun dumpContainsRecentEvents() {
        DebugBus.record(DebugBus.Level.WARN, "voice", "engine unavailable")
        val dump = DebugBus.dump()
        assertTrue(dump.contains("W voice: engine unavailable"))
    }

    @Test
    fun summaryIsThreeLines() {
        DebugBus.record(DebugBus.Level.ERROR, "ninekey", "commit failed")
        val lines = DebugBus.summaryLines()
        assertEquals(3, lines.size)
        assertTrue(lines[0].startsWith("debugBus: entries=1/512"))
        assertTrue(lines[1].contains("[ERROR] ninekey"))
        assertTrue(lines[2].contains("debugBus.errors: 1"))
    }

    @Test
    fun crashDumpRetainsFiveFiles() {
        val dir = Files.createTempDirectory("debugbus-retain").toFile()
        try {
            repeat(7) { index ->
                DebugBus.record(DebugBus.Level.INFO, "t", "m$index")
                val file = DebugBus.writeCrashDump(
                    dir,
                    Thread.currentThread(),
                    IllegalStateException("boom$index"),
                    1_700_000_000_000L + index * 1_000L,
                )
                assertTrue(file != null && file.exists())
            }
            val files = dir.listFiles { file -> file.name.startsWith("crash-") && file.name.endsWith(".txt") }
            assertEquals(DebugBus.RETAINED_CRASH_DUMPS, files?.size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun crashDumpStaysUnderLimitAndContainsBus() {
        repeat(512) { index ->
            DebugBus.record(DebugBus.Level.INFO, "ninekey", "event-$index-" + "x".repeat(340))
        }
        val dir = Files.createTempDirectory("debugbus-size").toFile()
        try {
            val file = DebugBus.writeCrashDump(dir, Thread.currentThread(), RuntimeException("boom"))
            assertTrue(file != null && file.exists())
            assertTrue(file!!.length() <= DebugBus.MAX_CRASH_DUMP_BYTES)
            assertTrue(file.readText().contains("--- debug bus (last 512) ---"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun concurrentRecordsStayBounded() {
        val threads = 8
        val perThread = 200
        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        repeat(threads) { thread ->
            pool.execute {
                start.await()
                repeat(perThread) { index ->
                    DebugBus.record(DebugBus.Level.DEBUG, "t$thread", "m$index")
                }
            }
        }
        start.countDown()
        pool.shutdown()
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS))
        assertEquals(DebugBus.CAPACITY, DebugBus.size())
        assertEquals((threads * perThread - DebugBus.CAPACITY).toLong(), DebugBus.dropped())
    }
}
