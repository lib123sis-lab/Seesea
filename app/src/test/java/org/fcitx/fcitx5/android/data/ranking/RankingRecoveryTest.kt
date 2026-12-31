// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.ranking

import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker.Kind
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

class RankingRecoveryTest {
    @get:Rule val temp = TemporaryFolder()
    private fun file(name: String) = File(temp.root, name)
    private var fail = ""
    private fun store(name: String) = UserCandidateRanker.FileStorage(file(name)) { source, target ->
        if (target.name == fail) throw IOException("synthetic replacement failure")
        Files.move(source.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    }
    private fun open() = UserCandidateRanker(store("usage.tsv"), clock = { 200L },
        skipStorage = store("skips.tsv"), selectionStorage = store("selections.tsv"))

    @Test fun inaccessibleIsNotEmptyAndRecoveryReplaysBothSignsOnlyOnce() {
        class Memory(var value: String, var denied: Boolean = false) : UserCandidateRanker.Storage {
            var writes = 0
            override fun read(): String {
                if (denied) throw IOException("synthetic unavailable")
                return value
            }
            override fun write(content: String) { writes++; value = content }
        }
        val usage = Memory("ni\t你\t3.0\t100\n")
        val taps = Memory("ni\t你\t2\t100\t100\n", denied = true)
        val skips = Memory("ni\t拟\t3\t100\n")
        val ranker = UserCandidateRanker(usage, clock = { 200L }, selectionStorage = taps, skipStorage = skips)
        ranker.record("你", "ni", Kind.UNDO)
        ranker.record("妮", "ni", Kind.SELECT)
        ranker.recordSkip("ni", "拟")
        ranker.flush()
        assertFalse(ranker.usageReady)
        assertTrue(runCatching { ranker.backupSnapshot() }.isFailure)
        assertEquals(0, usage.writes + taps.writes + skips.writes)
        taps.denied = false
        ranker.flushChecked()
        val loaded = UserCandidateRanker(usage, clock = { 200L }, selectionStorage = taps, skipStorage = skips)
        assertEquals(mapOf("你" to 2.0, "妮" to 1.0), loaded.entries().associate { it.word to it.count })
        assertEquals(4, loaded.skipCount("ni", "拟"))
        assertTrue(loaded.backupSnapshot().selections.contains("ni\t你\t1\t"))
    }

    @Test fun unreadableAndInterruptedWritesPreserveCompleteDatabase() {
        val storage = store("usage.tsv")
        assertNull(storage.read())
        storage.write("old")
        fail = "usage.tsv"
        assertTrue(runCatching { storage.write("new") }.exceptionOrNull() is IOException)
        assertEquals("old", storage.read())
        assertTrue(runCatching {
            storage.disk.writeBuffered { it.write("partial"); throw IOException("synthetic ENOSPC") }
        }.isFailure)
        assertEquals("old", storage.read())
        assertFalse(file("usage.tsv.tmp").exists())
        assertTrue(file("blocked").mkdir())
        assertTrue(runCatching { store("blocked").read() }.exceptionOrNull() is IOException)
    }

    @Test fun failedDeltaAndUncommittedTemporaryFilesNeverReplaceLastCommit() {
        val ranker = open()
        ranker.record("星", "xing", Kind.SELECT)
        ranker.flushChecked()
        val original = file("usage.tsv").readText()
        ranker.record("星", "xing", Kind.SELECT)
        ranker.recordSkip("xing", "行")
        ranker.flushChecked()
        assertEquals(original, file("usage.tsv").readText())
        val delta = file("usage.tsv.delta").readText()
        fail = "usage.tsv.delta"
        ranker.record("星", "xing", Kind.UNDO)
        assertTrue(runCatching { ranker.flushChecked() }.isFailure)
        assertEquals(delta, file("usage.tsv.delta").readText())
        file("usage.tsv.delta.tmp").writeText("half")
        val reopened = open()
        assertEquals(2.0, reopened.entries().single().count, 0.0)
        assertEquals("星", reopened.selectionSlots("xing")?.first)
        assertEquals(1, reopened.skipCount("xing", "行"))
        fail = ""
        ranker.flushChecked()
        val retried = open()
        assertEquals(1.0, retried.entries().single().count, 0.0)
        assertEquals("星", retried.selectionSlots("xing")?.visible)
        retried.record("星", "xing", Kind.UNDO)
        retried.flushChecked()
        assertTrue(open().entries().isEmpty())
    }

    @Test fun fullJournalRecoversBetweenCheckpointReplacementsAndNeverDoubleCounts() {
        val ranker = open()
        ranker.record("星", "xing", Kind.SELECT)
        ranker.flushChecked()
        repeat(1024) { ranker.record("月", "y$it", Kind.SELECT) }
        ranker.record("星", "xing", Kind.SELECT)
        fail = "selections.tsv"
        // Force a full checkpoint even if background batches were already persisted.
        ranker.merge(listOf(UserCandidateRanker.Entry("other", "合成", 1.0, 200)))
        assertTrue(runCatching { ranker.flushChecked() }.isFailure)
        assertTrue(file("usage.tsv.delta").readText().startsWith("full1\n"))
        val recovered = open()
        assertEquals(1026, recovered.entries().size)
        assertEquals("星", recovered.selectionSlots("xing")?.first)
        fail = ""
        recovered.record("星", "xing", Kind.SELECT)
        recovered.flushChecked()
        assertFalse(file("usage.tsv.delta").exists())
        assertEquals(3.0, open().entries().single { it.word == "星" }.count, 0.0)
    }

    @Test fun truncatedDeltaPreventsReadAndAnySubsequentOverwrite() {
        file("usage.tsv").writeText("ni\t你\t1.0\t100\n")
        val broken = "delta1\nni\t你\t2.0\t200\t2\t200\nskips\n"
        file("usage.tsv.delta").writeText(broken)
        val ranker = open()
        ranker.record("合成", "hecheng", Kind.SELECT)
        assertTrue(runCatching { ranker.flushChecked() }.isFailure)
        assertEquals(broken, file("usage.tsv.delta").readText())
        file("usage.tsv.delta").appendText("end\n")
        ranker.flushChecked()
        assertEquals(2, open().entries().size)
    }
}
