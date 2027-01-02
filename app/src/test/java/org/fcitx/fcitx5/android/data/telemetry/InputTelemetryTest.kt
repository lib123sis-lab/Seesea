/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.data.telemetry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * JVM tests for the telemetry ring buffer, flush batching and summary math. No Android classes are
 * touched: persistence goes through [TelemetryStore] and time through an injected clock.
 */
class InputTelemetryTest {

    // ---------------------------------------------------------------- test doubles

    private class FakeStore(initial: List<String> = emptyList()) : TelemetryStore {
        val lines: MutableList<String> = Collections.synchronizedList(initial.toMutableList())
        var appendCalls = 0
        var replaceCalls = 0
        var clearCalls = 0

        override fun append(lines: List<String>) {
            appendCalls++
            this.lines += lines
        }

        override fun replace(lines: List<String>) {
            replaceCalls++
            this.lines.clear()
            this.lines += lines
        }

        override fun readLines(): List<String> = synchronized(lines) { lines.toList() }

        override fun clear() {
            clearCalls++
            lines.clear()
        }
    }

    private fun event(
        timestamp: Long = 0L,
        preedit: Int = 4,
        top: Int = 6,
        chosen: Int = 0,
        layer: TelemetryLayer = TelemetryLayer.ENGINE,
        committed: Int = 2,
        autocorrect: Boolean = false,
    ) = TelemetryEvent(timestamp, preedit, top, chosen, layer, committed, autocorrect)

    private fun telemetry(
        store: TelemetryStore = FakeStore(),
        clock: () -> Long = AtomicLong(0L)::get,
        enabled: () -> Boolean = { true },
        capacity: Int = InputTelemetry.MAX_EVENTS,
        batchSize: Int = InputTelemetry.BATCH_SIZE,
    ) = InputTelemetry(store, clock, enabled, capacity, batchSize)

    // ---------------------------------------------------------------- recording

    @Test
    fun `records are retained and counted`() {
        val store = FakeStore()
        val telemetry = telemetry(store, batchSize = 100)
        repeat(3) { telemetry.record(event()) }

        val summary = telemetry.summary()
        assertEquals(3, summary.events)
        assertEquals(3, summary.picks)
        assertEquals(0, store.lines.size) // below batch size: nothing written yet
    }

    @Test
    fun `ring buffer drops the oldest events beyond capacity`() {
        val telemetry = telemetry(capacity = 3, batchSize = 100)
        repeat(5) { index -> telemetry.record(event(chosen = index)) }

        assertEquals(3, telemetry.retainedCount())
        // 3 (index 2), 4 (index 3), 5 (index 4) survive
        assertEquals(3, telemetry.summary().events)
        assertEquals(3.0, telemetry.summary().averageRank, 0.0001)
    }

    @Test
    fun `timestamp comes from the injected clock`() {
        val now = AtomicLong(1_700_000_000_000L)
        val store = FakeStore()
        val telemetry = telemetry(store, clock = now::get, batchSize = 1)
        telemetry.record(preeditLength = 4, topCandidateLength = 6, chosenIndex = 0, layer = TelemetryLayer.ENGINE, committedLength = 2)

        val line = store.lines.single()
        assertTrue(line.startsWith("1700000000000\t"))
    }

    // ---------------------------------------------------------------- summary

    @Test
    fun `summary computes top-1 rate and average rank`() {
        val telemetry = telemetry(batchSize = 100)
        telemetry.record(event(chosen = 0))
        telemetry.record(event(chosen = 0))
        telemetry.record(event(chosen = 2))
        telemetry.record(event(chosen = 4))
        telemetry.record(event(chosen = -1)) // committed without a candidate tap

        val summary = telemetry.summary()
        assertEquals(5, summary.events)
        assertEquals(4, summary.picks)
        assertEquals(2, summary.topOnePicks)
        assertEquals(0.5, summary.topOneRate, 0.0001)
        assertEquals(1.5, summary.averageRank, 0.0001)
    }

    @Test
    fun `summary counts every layer and orders them by frequency`() {
        val telemetry = telemetry(batchSize = 100)
        repeat(3) { telemetry.record(event(layer = TelemetryLayer.LEARNED)) }
        repeat(5) { telemetry.record(event(layer = TelemetryLayer.ENGINE)) }
        telemetry.record(event(layer = TelemetryLayer.CLIPBOARD))

        val byLayer = telemetry.summary().byLayer
        assertEquals(5, byLayer[TelemetryLayer.ENGINE])
        assertEquals(3, byLayer[TelemetryLayer.LEARNED])
        assertEquals(1, byLayer[TelemetryLayer.CLIPBOARD])
        assertEquals(TelemetryLayer.ENGINE, byLayer.keys.first())
    }

    @Test
    fun `summary computes average lengths and autocorrect rate`() {
        val telemetry = telemetry(batchSize = 100)
        telemetry.record(event(preedit = 4, committed = 2, autocorrect = true))
        telemetry.record(event(preedit = 8, committed = 2, autocorrect = false))
        telemetry.record(event(preedit = 6, committed = 6, autocorrect = false))
        telemetry.record(event(preedit = 6, committed = 2, autocorrect = false))

        val summary = telemetry.summary()
        assertEquals(6.0, summary.averagePreeditLength, 0.0001)
        assertEquals(3.0, summary.averageCommittedLength, 0.0001)
        assertEquals(0.25, summary.autocorrectRate, 0.0001)
    }

    @Test
    fun `empty telemetry reports zeroes`() {
        val summary = telemetry().summary()
        assertEquals(0, summary.events)
        assertEquals(0.0, summary.topOneRate, 0.0)
        assertEquals(0.0, summary.averageRank, 0.0)
        assertFalse(summary.isNotEmpty)
    }

    // ---------------------------------------------------------------- enable switch

    @Test
    fun `disabled telemetry records nothing and never touches the store`() {
        val store = FakeStore()
        val telemetry = telemetry(store, enabled = { false }, batchSize = 1)
        repeat(10) { telemetry.record(event()) }

        assertEquals(0, telemetry.retainedCount())
        assertEquals(0, store.appendCalls)
        assertEquals(0, telemetry.summary().events)
    }

    @Test
    fun `turning collection off stops further writes`() {
        val store = FakeStore()
        var on = true
        val telemetry = telemetry(store, enabled = { on }, batchSize = 1)
        telemetry.record(event())
        assertEquals(1, store.lines.size)

        on = false
        telemetry.record(event())
        assertEquals(1, store.lines.size)
        assertEquals(1, telemetry.summary().events)
    }

    @Test
    fun `a backup persists even a partial batch before restart`() {
        val store = FakeStore()
        val workers = mutableListOf<() -> Unit>()
        val log = InputTelemetry(store, batchSize = 2, dispatcher = { workers.add(it) })
        repeat(3) { log.record(event(timestamp = it.toLong())) }
        assertTrue(store.lines.isEmpty())
        val exported = log.exportBytes()
        assertTrue(exported.contentEquals(telemetry(store).exportBytes()))
        workers.forEach { it() }
        assertEquals(3, store.lines.size)
        assertEquals(2, store.appendCalls)
    }

    @Test
    fun `a failed merge does not displace live or pending events`() {
        val store = FakeStore()
        val unavailable = object : TelemetryStore by store {
            override fun replace(lines: List<String>) = error("storage unavailable")
        }
        val log = telemetry(unavailable)
        log.record(event(timestamp = 1))
        val imported = telemetry().apply { record(event(timestamp = 2)) }
        assertTrue(runCatching { log.merge(imported.exportBytes().decodeToString()) }.isFailure)
        log.flush()
        assertEquals(1, log.retainedCount())
        assertEquals(1, telemetry(store).retainedCount())
    }

    @Test
    fun `a pick during replacement survives both merge and restart`() {
        val store = FakeStore()
        lateinit var log: InputTelemetry
        val racing = object : TelemetryStore by store {
            override fun replace(lines: List<String>) {
                log.record(event(timestamp = 3))
                store.replace(lines)
            }
        }
        log = telemetry(racing)
        log.record(event(timestamp = 1))
        val imported = telemetry().apply { record(event(timestamp = 2)) }
        assertEquals(1, log.merge(imported.exportBytes().decodeToString()))
        assertEquals(3, log.retainedCount())
        assertTrue(log.exportBytes().contentEquals(telemetry(store).exportBytes()))
        assertEquals(3, store.lines.size)
    }

    // ---------------------------------------------------------------- flushing

    @Test
    fun `reaching the batch size flushes to the store`() {
        val store = FakeStore()
        val telemetry = telemetry(store, batchSize = 3)
        repeat(2) { telemetry.record(event()) }
        assertEquals(0, store.lines.size)

        telemetry.record(event())
        assertEquals(3, store.lines.size)
        assertEquals(1, store.appendCalls)
    }

    @Test
    fun `flush writes pending events immediately`() {
        val store = FakeStore()
        val telemetry = telemetry(store, batchSize = 100)
        telemetry.record(event())
        telemetry.record(event())
        assertEquals(0, store.lines.size)

        telemetry.flush()
        assertEquals(2, store.lines.size)
        // Flushing twice is harmless.
        telemetry.flush()
        assertEquals(2, store.lines.size)
    }

    @Test
    fun `events survive a process restart through the store`() {
        val store = FakeStore()
        telemetry(store, batchSize = 1).apply {
            record(event(chosen = 0))
            record(event(chosen = 3))
        }

        val reloaded = telemetry(store)
        val summary = reloaded.summary()
        assertEquals(2, summary.events)
        assertEquals(1, summary.topOnePicks)
        assertEquals(1.5, summary.averageRank, 0.0001)
    }

    @Test
    fun `malformed lines are ignored instead of throwing`() {
        val store = FakeStore(
            listOf(
                "# fcitx5-android input telemetry v1",
                "timestamp\tpreedit_length",
                "not-a-timestamp\t4\t6\t0\tENGINE\t2\t0",
                "1700000000000\t4\t6\t0\tNOT_A_LAYER\t2\t0",
                "1700000000000\t4\t6\t-1\tCLIPBOARD\t2\t1",
            )
        )
        val telemetry = telemetry(store)
        val summary = telemetry.summary()
        assertEquals(1, summary.events)
        assertEquals(0, summary.picks)
        assertEquals(1.0, summary.autocorrectRate, 0.0001)
    }

    // ---------------------------------------------------------------- compaction

    @Test
    fun `compaction keeps the file within one ring buffer`() {
        val store = FakeStore()
        val telemetry = telemetry(store, capacity = 4, batchSize = 1)
        repeat(10) { telemetry.record(event(chosen = it)) }

        assertEquals(4, store.lines.size)
        assertTrue(store.replaceCalls >= 1)
        // The compacted file holds only the freshest events.
        assertEquals(4, telemetry.summary().events)
    }

    // ---------------------------------------------------------------- export

    @Test
    fun `export writes header, summary and rows`() {
        val telemetry = telemetry(batchSize = 1)
        telemetry.record(event(chosen = 0, layer = TelemetryLayer.LEARNED))
        telemetry.record(event(chosen = -1, layer = TelemetryLayer.ENGINE))

        val output = buildString { telemetry.export(this) }
        val lines = output.trim().lines()
        assertEquals(InputTelemetry.HEADER_COMMENT, lines[0])
        assertTrue(lines[1].startsWith("# events=2 picks=1"))
        assertEquals(InputTelemetry.TSV_HEADER, lines[2])
        assertEquals(2, lines.size - 3)
        assertTrue(lines[3].contains("\tLEARNED\t"))
    }

    @Test
    fun `period summary filters retained events without changing history`() {
        val log = telemetry()
        log.record(event(timestamp = 10, chosen = 1))
        log.record(event(timestamp = 20, chosen = 0))
        log.record(event(timestamp = 30, chosen = 0))

        val recent = log.summary(sinceMillis = 20)
        assertEquals(2, recent.events)
        assertEquals(2, recent.topOnePicks)
        assertEquals(3, log.summary().events)
    }

    @Test
    fun `failed disk clear preserves the visible statistics`() {
        val stored = FakeStore()
        val failing = object : TelemetryStore by stored {
            override fun clear() = error("Simulated filesystem failure")
        }
        val log = InputTelemetry(failing, batchSize = 1, dispatcher = { it() })
        log.record(event())

        assertTrue(runCatching { log.clear() }.isFailure)
        assertEquals(1, log.summary().events)
        assertEquals(1, stored.lines.size)
    }

    @Test
    fun `clear drops memory and store contents`() {
        val store = FakeStore()
        val telemetry = telemetry(store, batchSize = 1)
        repeat(2) { telemetry.record(event()) }
        assertEquals(2, store.lines.size)

        telemetry.clear()
        assertEquals(0, telemetry.summary().events)
        assertTrue(store.lines.isEmpty())
        assertEquals(1, store.clearCalls)
    }

    @Test
    fun `queued batch cannot restore cleared records`() {
        val store = FakeStore()
        val queued = mutableListOf<() -> Unit>()
        val log = InputTelemetry(store, batchSize = 1, dispatcher = { queued += it })
        log.record(event(timestamp = 1))
        log.clear()
        queued.forEach { it() }
        assertTrue(store.lines.isEmpty())
        assertEquals(0, telemetry(store).summary().events)
    }

    @Test
    fun `queued pre-merge batch cannot duplicate merged records`() {
        val store = FakeStore()
        val queued = mutableListOf<() -> Unit>()
        val log = InputTelemetry(store, batchSize = 1, dispatcher = { queued += it })
        log.record(event(timestamp = 1))
        val imported = telemetry(batchSize = 1).apply { record(event(timestamp = 2)) }
        assertEquals(1, log.merge(buildString { imported.export(this) }))
        queued.forEach { it() }
        assertEquals(2, store.lines.size)
        assertEquals(2, telemetry(store).summary().events)
    }

    @Test
    fun `compaction preserves later queued batches without duplication`() {
        val store = FakeStore()
        val queued = mutableListOf<() -> Unit>()
        val log = InputTelemetry(store, capacity = 2, batchSize = 1, dispatcher = { queued += it })
        repeat(4) { log.record(event(timestamp = it.toLong())) }
        queued.forEach { it() }
        assertEquals(listOf(2L, 3L), store.lines.map { it.substringBefore('\t').toLong() })
    }

    @Test
    fun `synchronous flush cannot overtake an older queued batch`() {
        val store = FakeStore()
        val queued = mutableListOf<() -> Unit>()
        val log = InputTelemetry(store, capacity = 2, batchSize = 2, dispatcher = { queued += it })
        repeat(3) { log.record(event(timestamp = it.toLong())) }
        log.flush()
        queued.forEach { it() }
        assertEquals(listOf(1L, 2L), store.lines.map { it.substringBefore('\t').toLong() })
    }

    @Test
    fun `clear waits for an already running append before deleting`() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val clearStarted = CountDownLatch(1)
        val clearFinished = CountDownLatch(1)
        val persisted = Collections.synchronizedList(mutableListOf<String>())
        val store = object : TelemetryStore {
            override fun append(lines: List<String>) {
                started.countDown()
                check(release.await(3, TimeUnit.SECONDS))
                persisted.addAll(lines)
            }
            override fun replace(lines: List<String>) { persisted.clear(); persisted.addAll(lines) }
            override fun readLines(): List<String> = synchronized(persisted) { persisted.toList() }
            override fun clear() { persisted.clear() }
        }
        val queued = mutableListOf<() -> Unit>()
        val log = InputTelemetry(store, batchSize = 1, dispatcher = { queued += it })
        log.record(event())
        val writer = Thread { queued.single()() }.apply { start() }
        var clearer: Thread? = null
        try {
            assertTrue(started.await(3, TimeUnit.SECONDS))
            clearer = Thread {
                clearStarted.countDown()
                log.clear()
                clearFinished.countDown()
            }.apply { start() }
            assertTrue(clearStarted.await(3, TimeUnit.SECONDS))
            assertFalse(clearFinished.await(100, TimeUnit.MILLISECONDS))
        } finally {
            release.countDown()
            writer.join(3000)
            clearer?.join(3000)
        }
        assertEquals(0L, clearFinished.count)
        assertTrue(persisted.isEmpty())
    }

    @Test
    fun `record does not wait for an in-flight store append`() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val recorded = CountDownLatch(1)
        val store = object : TelemetryStore {
            override fun append(lines: List<String>) {
                started.countDown()
                check(release.await(3, TimeUnit.SECONDS))
            }
            override fun replace(lines: List<String>) = Unit
            override fun readLines(): List<String> = emptyList()
            override fun clear() = Unit
        }
        val queued = Collections.synchronizedList(mutableListOf<() -> Unit>())
        val log = InputTelemetry(store, batchSize = 1, dispatcher = { queued += it })
        log.record(event(timestamp = 1))
        val writer = Thread { queued.first()() }.apply { start() }
        var recorder: Thread? = null
        try {
            assertTrue(started.await(3, TimeUnit.SECONDS))
            recorder = Thread {
                log.record(event(timestamp = 2))
                recorded.countDown()
            }.apply { start() }
            assertTrue("record waited for a disk append", recorded.await(2, TimeUnit.SECONDS))
        } finally {
            release.countDown()
            writer.join(3000)
            recorder?.join(3000)
        }
        assertEquals(2, log.summary().events)
    }

    @Test
    fun `ranker refreshes when full ring content changes without count change`() {
        val log = telemetry(capacity = 2, batchSize = 100)
        repeat(2) { log.record(event(layer = TelemetryLayer.ENGINE)) }
        assertEquals(2, log.feedbackRanker().samples("ENGINE"))
        repeat(2) { log.record(event(layer = TelemetryLayer.OTHER)) }
        assertEquals(0, log.feedbackRanker().samples("ENGINE"))
        assertEquals(2, log.feedbackRanker().samples("OTHER"))
    }

    @Test
    fun `ranker refreshes after clear and repopulate with the same count`() {
        val log = telemetry(capacity = 2, batchSize = 100)
        log.record(event(layer = TelemetryLayer.ENGINE))
        assertEquals(1, log.feedbackRanker().samples("ENGINE"))
        log.clear()
        log.record(event(layer = TelemetryLayer.OTHER))
        assertEquals(0, log.feedbackRanker().samples("ENGINE"))
        assertEquals(1, log.feedbackRanker().samples("OTHER"))
    }

    // ---------------------------------------------------------------- export / import

    @Test
    fun `export bytes round trip through merge`() {
        val source = telemetry(FakeStore(), batchSize = 1)
        source.record(event(timestamp = 1, chosen = 0))
        source.record(event(timestamp = 2, chosen = 3))
        val document = String(source.exportBytes(), Charsets.UTF_8)

        val targetStore = FakeStore()
        val target = telemetry(targetStore, capacity = 10, batchSize = 1)
        assertEquals(2, target.merge(document))

        assertEquals(2, target.retainedCount())
        // the merged state replaces the log, so re-importing the same archive cannot double count
        assertEquals(2, targetStore.lines.size)
        assertEquals(1, targetStore.replaceCalls)
        assertEquals(0, target.merge(document))
        assertEquals(2, target.retainedCount())
    }

    @Test
    fun `merge keeps newer local events and trims to capacity`() {
        val store = FakeStore()
        val telemetry = telemetry(store, capacity = 2, batchSize = 1)
        val archive = telemetry(FakeStore(), batchSize = 1).also {
            it.record(event(timestamp = 1))
            it.record(event(timestamp = 2))
        }.exportBytes().toString(Charsets.UTF_8)

        telemetry.record(event(timestamp = 10, chosen = 4))
        assertEquals(2, telemetry.merge(archive))

        // newest by timestamp survive: local 10 and archive 2; archive 1 fell off the cap
        assertEquals(2, telemetry.retainedCount())
        assertEquals(2, telemetry.summary().events)
        assertEquals(2, store.lines.size)
    }

    @Test
    fun `merge ignores an empty or malformed document`() {
        val telemetry = telemetry(FakeStore(), batchSize = 1)

        assertEquals(0, telemetry.merge(""))
        assertEquals(0, telemetry.merge("# comment only\nbroken\tline"))

        assertEquals(0, telemetry.retainedCount())
    }

    // ---------------------------------------------------------------- concurrency

    @Test
    fun `concurrent records are thread safe and respect the ring cap`() {
        val store = FakeStore()
        val telemetry = telemetry(store, capacity = 500, batchSize = 16)
        val threads = 8
        val perThread = 100
        val start = CountDownLatch(1)
        val workers = (0 until threads).map { worker ->
            Thread {
                start.await()
                repeat(perThread) { index ->
                    telemetry.record(event(chosen = index % 5, layer = TelemetryLayer.ENGINE))
                }
            }.also { it.start() }
        }
        start.countDown()
        workers.forEach { it.join() }
        telemetry.flush()

        assertEquals(500, telemetry.retainedCount())
        assertEquals(500, telemetry.summary().events)
        assertEquals(500, store.lines.size)
        assertEquals(telemetry.summary().events, store.lines.size)
    }
}
