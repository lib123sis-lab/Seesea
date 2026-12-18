package org.fcitx.fcitx5.android.data.ranking
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class LearningMemoryRecoveryTest {
    @get:Rule val temp = TemporaryFolder()
    @Test fun malformedRowsAreSkippedAndValidRowsSurviveFileReload() {
        val file = File(temp.root, "synthetic-personal.tsv")
        file.writeText("fixture.pkg\t合成甲\t2.0\t1000\ninvalid\nfixture.pkg\t坏行\tNaN\t1\n")
        val storage = testFileStorage(file)
        val memory = LearningMemory(storage, clock = { 2000 })
        assertEquals(listOf("合成甲"), memory.rows().map { it.word })
        memory.record("fixture.pkg", "合成乙", 2000)
        memory.flush()
        val reopened = LearningMemory(storage, clock = { 2000 })
        assertEquals(setOf("合成甲", "合成乙"), reopened.rows().map { it.word }.toSet())
        assertFalse(file.readText().contains("invalid"))
    }
    @Test fun failedWriteMustRemainDirtyForExplicitRetry() {
        class Flaky : LearningMemory.Storage {
            var attempts = 0
            var saved: String? = "fixture.pkg\t合成旧词\t2.0\t500\n"
            override fun read(): String? = saved
            override fun write(content: String) { attempts++; if (attempts == 1) error("synthetic IO failure"); saved = content }
        }
        val disk = Flaky()
        val memory = LearningMemory(disk, clock = { 1000 })
        memory.record("fixture.pkg", "合成甲", 1000)
        memory.flush()
        assertTrue(disk.saved.orEmpty().contains("合成旧词"))
        assertFalse(disk.saved.orEmpty().contains("合成甲"))
        memory.flush()
        assertEquals(2, disk.attempts)
        assertTrue(disk.saved.orEmpty().contains("合成甲"))
        assertTrue(disk.saved.orEmpty().contains("合成旧词"))
    }
    @Test fun transientReadFailureMustNotEraseExistingRows() {
        class Flaky : LearningMemory.Storage {
            var content = "fixture.pkg\t合成旧词\t3.0\t1000\n"
            var first = true
            override fun read(): String { if (first) { first = false; error("synthetic read failure") }; return content }
            override fun write(content: String) { this.content = content }
        }
        val disk = Flaky()
        val memory = LearningMemory(disk, clock = { 2000 })
        memory.record("fixture.pkg", "合成新词", 2000)
        memory.flush()
        assertTrue(disk.content.contains("合成旧词"))
        assertTrue(disk.content.contains("合成新词"))
    }
    @Test fun readFailuresQueuePositiveAndNegativeUpdatesUntilRecovery() {
        class Flaky : LearningMemory.Storage {
            var content = "fixture.pkg\t合成旧词\t3.0\t1000\n"
            var failures = 2
            override fun read(): String { if (failures-- > 0) throw java.io.IOException("synthetic denied"); return content }
            override fun write(content: String) { this.content = content }
        }
        val disk = Flaky()
        val memory = LearningMemory(disk, clock = { 2000 })
        memory.record("fixture.pkg", "合成旧词", 2000, -1.0)
        memory.record("fixture.pkg", "合成新词", 2000, 1.0)
        memory.flush()
        val reopened = LearningMemory(disk, clock = { 2000 })
        assertEquals(2.0, reopened.rows().single { it.word == "合成旧词" }.count, 0.001)
        assertEquals(1.0, reopened.rows().single { it.word == "合成新词" }.count, 0.001)
    }
    @Test fun concurrentRecordAndFlushCannotReplaceANewerSnapshotWithAnOlderOne() {
        class Delayed : LearningMemory.Storage {
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            val secondWritten = CountDownLatch(1)
            @Volatile var content = ""
            var writes = 0
            override fun read(): String? = null
            override fun write(content: String) {
                val n = synchronized(this) { ++writes }
                if (n == 1) { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)) }
                this.content = content
                if (n == 2) secondWritten.countDown()
            }
        }
        val disk = Delayed()
        val memory = LearningMemory(disk, clock = { 2000 })
        memory.record("fixture.pkg", "合成甲", 1000)
        val first = Thread { memory.flush() }.apply { start() }
        assertTrue(disk.entered.await(5, TimeUnit.SECONDS))
        memory.record("fixture.pkg", "合成乙", 2000)
        val second = Thread { memory.flush() }.apply { start() }
        disk.secondWritten.await(1, TimeUnit.SECONDS)
        disk.release.countDown()
        first.join(5000); second.join(5000)
        assertFalse(first.isAlive); assertFalse(second.isAlive)
        assertTrue(disk.content.contains("合成甲"))
        assertTrue(disk.content.contains("合成乙"))
    }
    @Test fun filesystemReadFailureIsNotMisreportedAsAnEmptyDatabase() {
        val directoryInsteadOfFile = temp.newFolder("synthetic-denied")
        try {
            LearningMemory.FileStorage(directoryInsteadOfFile).read()
            fail("non-regular database must fail closed")
        } catch (_: java.io.IOException) { }
    }
    @Test fun persistentReadDenialDoesNotWriteUntilRecovery() {
        class Denied : LearningMemory.Storage {
            var denied = true
            var writes = 0
            var content = "fixture.pkg\t合成旧词\t3.0\t1000\n"
            override fun read(): String { if (denied) throw java.nio.file.AccessDeniedException("synthetic"); return content }
            override fun write(content: String) { writes++; this.content = content }
        }
        val disk = Denied()
        val memory = LearningMemory(disk, clock = { 2000 })
        repeat(25) { memory.record("fixture.pkg", "合成新词", 2000) }
        memory.flush()
        assertEquals(0, disk.writes)
        assertTrue(disk.content.contains("合成旧词"))
        disk.denied = false
        memory.flush()
        val reopened = LearningMemory(disk, clock = { 2000 })
        assertEquals(3.0, reopened.rows().single { it.word == "合成旧词" }.count, .001)
        assertEquals(25.0, reopened.rows().single { it.word == "合成新词" }.count, .001)
    }
    @Test fun overlappingBatchSavesCannotOverwriteTheNewerData() {
        class Delayed : LearningMemory.Storage {
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            @Volatile var content = ""
            var writes = 0
            override fun read(): String? = content.takeIf { it.isNotEmpty() }
            override fun write(content: String) {
                val n = synchronized(this) { ++writes }
                if (n == 1) { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)) }
                this.content = content
            }
        }
        val disk = Delayed()
        val memory = LearningMemory(disk, clock = { 2000 })
        val first = Thread { repeat(20) { memory.record("fixture.pkg", "合成甲", 1000) } }.apply { start() }
        assertTrue(disk.entered.await(5, TimeUnit.SECONDS))
        val second = Thread { repeat(20) { memory.record("fixture.pkg", "合成乙", 2000) } }.apply { start() }
        disk.release.countDown()
        first.join(5000); second.join(5000)
        assertFalse(first.isAlive); assertFalse(second.isAlive)
        val reopened = LearningMemory(disk, clock = { 2000 })
        assertEquals(20.0, reopened.rows().single { it.word == "合成甲" }.count, .001)
        assertEquals(20.0, reopened.rows().single { it.word == "合成乙" }.count, .001)
    }
    @Test fun failedReplacementDoesNotDeleteAnExistingDirectory() {
        val destination = temp.newFolder("synthetic-protected")
        try {
            LearningMemory.FileStorage(destination).write("synthetic data")
            fail("directory target must fail")
        } catch (_: java.io.IOException) { }
        assertTrue(destination.isDirectory)
    }
}
