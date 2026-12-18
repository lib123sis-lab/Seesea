package org.fcitx.fcitx5.android.data.ranking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * 二.2 三层记忆：衰减、跨包隔离、personal.tsv round-trip、与 usage.tsv 的兼容。
 */
class LearningMemoryTest {

    private val now = 1_700_000_000_000L
    private val day = 24L * 60L * 60L * 1000L

    private val wechat = "com.tencent.mm"
    private val chrome = "com.android.chrome"

    private class MemoryStorage : UserCandidateRanker.Storage, LearningMemory.Storage {
        var content: String? = null
        override fun read(): String? = content
        override fun write(content: String) {
            this.content = content
        }
    }

    private fun memory(storage: LearningMemory.Storage? = null): LearningMemory =
        LearningMemory(storage, clock = { now })

    @Test fun nextUseDoesNotRestoreTheOriginalUndecayedCount() {
        val memory = memory()
        repeat(8) { memory.record(wechat, "早", now) }
        val later = now + 90 * day
        memory.record(wechat, "早", later)
        val layers = memory.layers(wechat, "早", later)
        assertEquals(2.0, layers.packageLayer, 1e-9)
        assertEquals(1.0, layers.session, 1e-9)
    }

    @Test
    fun packageCountHalvesEveryHalfLife() {
        val memory = memory()
        memory.record(wechat, "在吗", now)

        assertEquals(1.0, memory.layers(wechat, "在吗", now).packageLayer, 1e-9)
        assertEquals(0.5, memory.layers(wechat, "在吗", now + 30 * day).packageLayer, 1e-9)
        assertEquals(0.25, memory.layers(wechat, "在吗", now + 60 * day).packageLayer, 1e-9)
        assertTrue(memory.boost(wechat, "在吗", now + 60 * day) < memory.boost(wechat, "在吗", now))
    }

    @Test
    fun thirtyDaysUnusedFallsBackTowardsDefault() {
        val memory = memory()
        memory.record(wechat, "收到", now)
        val fresh = memory.boost(wechat, "收到", now)
        val monthLater = memory.boost(wechat, "收到", now + 30 * day)
        assertTrue("30 天后应该明显掉下来", monthLater < fresh * 0.75)

        // 一年之后基本回到默认（加分接近 0）。
        assertTrue(memory.boost(wechat, "收到", now + 365 * day) < 0.05)
    }

    @Test
    fun sameWordIsIsolatedPerPackage() {
        val memory = memory()
        repeat(3) { memory.record(wechat, "在吗", now) }

        val inWechat = memory.layers(wechat, "在吗", now)
        val inChrome = memory.layers(chrome, "在吗", now)

        assertEquals(3.0, inWechat.packageLayer, 1e-9)
        // 应用层完全隔离：Chrome 里这个词一次都没用过。
        assertEquals(0.0, inChrome.packageLayer, 0.0)
        // 长期层是全应用汇总，所以 Chrome 里仍有很小的兜底权重。
        assertEquals(3.0, inChrome.longTerm, 1e-9)
        assertTrue(memory.boost(wechat, "在吗", now) > memory.boost(chrome, "在吗", now))
        assertTrue(memory.boost(chrome, "在吗", now) > 0.0)
    }

    @Test
    fun personalTsvRoundTrips() {
        val dir = Files.createTempDirectory("learning-memory").toFile()
        try {
            val file = File(dir, "personal.tsv")
            val first = memory(testFileStorage(file))
            first.record(wechat, "在吗", now)
            first.record(wechat, "在吗", now)
            first.record(chrome, "搜索", now)
            first.flush()

            assertTrue(file.isFile)
            val lines = file.readLines().filter { it.isNotBlank() }
            assertEquals(2, lines.size)
            assertTrue(lines.all { it.split('\t').size == 4 })

            val second = memory(testFileStorage(file))
            assertEquals(2.0, second.layers(wechat, "在吗", now).packageLayer, 1e-9)
            assertEquals(1.0, second.layers(chrome, "搜索", now).packageLayer, 1e-9)
            assertEquals(2, second.rows().size)
            // 会话层不进文件。
            assertEquals(0.0, second.layers(wechat, "在吗", now).session, 0.0)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun unflushedRecordsAreNotLostBeforeBatch() {
        val storage = MemoryStorage()
        val memory = memory(storage)
        memory.record(wechat, "在吗", now)
        // 一条记录还没到批量阈值，不写盘；flush 之后必须落盘。
        assertNull(storage.content)
        memory.flush()
        assertNotNull(storage.content)
        assertTrue(storage.content!!.startsWith("$wechat\t在吗\t1.0\t$now"))
    }

    @Test
    fun mergeTsvSumsCountsAndSkipsBadLines() {
        val source = memory()
        source.record(wechat, "在吗", now)
        source.record(wechat, "在吗", now)

        val target = memory()
        target.record(wechat, "在吗", now, weight = 5.0)
        assertEquals(1, target.mergeTsv(source.exportTsv()))
        assertEquals(7.0, target.layers(wechat, "在吗", now).packageLayer, 1e-9)

        assertEquals(0, target.mergeTsv("garbage\n\npkg\tword\tNaN\t1\npkg\tword\t1.0\n"))
    }

    @Test
    fun mergeCapsAtMaxCount() {
        val memory = memory()
        memory.record(wechat, "在吗", now, weight = LearningMemory.MAX_COUNT)
        val row = LearningMemory.MemoryRow(wechat, "在吗", LearningMemory.MAX_COUNT, now)
        memory.mergeRows(listOf(row))
        assertEquals(LearningMemory.MAX_COUNT, memory.layers(wechat, "在吗", now).packageLayer, 1e-9)
    }

    @Test
    fun negativeWeightRemovesRow() {
        val memory = memory()
        memory.record(wechat, "在吗", now)
        memory.penalize(wechat, "在吗", 1.5, now)
        assertTrue(memory.rows().isEmpty())
        assertEquals(0.0, memory.boost(wechat, "在吗", now), 0.0)
    }

    @Test
    fun threePassOversDeductOnce() {
        val memory = memory()
        memory.record(wechat, "在吗", now, weight = 3.0)

        memory.notePassedOver(wechat, "在吗", now)
        memory.notePassedOver(wechat, "在吗", now)
        assertEquals(3.0, memory.layers(wechat, "在吗", now).packageLayer, 1e-9)

        memory.notePassedOver(wechat, "在吗", now)
        assertEquals(2.5, memory.layers(wechat, "在吗", now).packageLayer, 1e-9)

        // 选中之后计数清零，再划过两次不应该再扣。
        memory.noteSelected(wechat, "在吗")
        memory.notePassedOver(wechat, "在吗", now)
        memory.notePassedOver(wechat, "在吗", now)
        assertEquals(2.5, memory.layers(wechat, "在吗", now).packageLayer, 1e-9)
    }

    @Test
    fun switchedClearsSessionButKeepsPackageCounts() {
        val memory = memory()
        memory.record(wechat, "在吗", now)
        assertEquals(1.0, memory.layers(wechat, "在吗", now).session, 1e-9)

        memory.noteSwitched(wechat)
        assertEquals(0.0, memory.layers(wechat, "在吗", now).session, 0.0)
        assertEquals(1.0, memory.layers(wechat, "在吗", now).packageLayer, 1e-9)
    }

    @Test
    fun topWordsFollowsDecayedWeight() {
        val memory = memory()
        repeat(3) { memory.record(wechat, "在吗", now) }
        memory.record(wechat, "收到", now)
        memory.record(chrome, "搜索", now)

        assertEquals(listOf("在吗", "收到"), memory.topWords(wechat, 10, now))
        assertEquals(listOf("搜索"), memory.topWords(chrome, 10, now))
    }

    @Test
    fun layersTsvExposesAllThreeLayers() {
        val memory = memory()
        memory.record(wechat, "在吗", now)
        val columns = memory.layersTsv(now).trim().split('\t')
        assertEquals(7, columns.size)
        assertEquals(wechat, columns[0])
        assertEquals("在吗", columns[1])
        assertEquals(1.0, columns[2].toDouble(), 1e-9)
        assertEquals(1.0, columns[3].toDouble(), 1e-9)
        assertEquals(1.0, columns[4].toDouble(), 1e-9)
        assertTrue(columns[5].toDouble() > 0.0)
        assertEquals(now.toString(), columns[6])
    }

    @Test
    fun exportEntriesFeedsTheUsageTable() {
        val memory = memory()
        memory.record(wechat, "在吗", now)
        memory.record(wechat, "在吗", now)

        val entries = memory.exportEntries(wechat)
        assertEquals(1, entries.size)
        assertEquals("在吗", entries.single().word)
        assertEquals(2.0, entries.single().count, 1e-9)

        val ranker = UserCandidateRanker(MemoryStorage(), clock = { now })
        ranker.mergeSummed(entries)
        assertEquals(2.0, ranker.entries().single().count, 1e-9)

        // 反向：usage.tsv 的条目也能并进记忆层。
        val incoming = listOf(UserCandidateRanker.Entry("xs", "笑", 4.0, now))
        assertEquals(1, memory.mergeEntries(incoming, chrome))
        assertEquals(4.0, memory.layers(chrome, "笑", now).packageLayer, 1e-9)
    }

    @Test
    fun signalWeightsMatchTheRankerKindSemantics() {
        // 记忆层只认权重，这里确认权重方向和 Kind 的语义一致，接线时不会错位。
        val memory = memory()
        memory.record(wechat, "选中", now, LearningSignal.SELECTED.memoryWeight)
        memory.record(wechat, "自动上屏", now, LearningSignal.COMMITTED.memoryWeight)
        assertEquals(1.0, memory.layers(wechat, "选中", now).packageLayer, 1e-9)
        assertEquals(0.5, memory.layers(wechat, "自动上屏", now).packageLayer, 1e-9)
        assertTrue(LearningSignal.SELECTED.memoryWeight > LearningSignal.COMMITTED.memoryWeight)
        assertTrue(LearningSignal.DELETED.memoryWeight < 0.0)
        assertTrue(LearningSignal.PASSED_OVER.memoryWeight < 0.0)
        // 二.3 的默认权重：上屏后删除比一次点选更重，切走次之。
        assertEquals(1.5, UserCandidateRanker.DELETE_AFTER_COMMIT_WEIGHT, 0.0)
        assertEquals(1.0, UserCandidateRanker.SWITCHED_WEIGHT, 0.0)
    }
}
