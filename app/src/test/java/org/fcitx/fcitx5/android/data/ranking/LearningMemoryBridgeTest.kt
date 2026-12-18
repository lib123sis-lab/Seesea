package org.fcitx.fcitx5.android.data.ranking

import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * 二.2 桥接测试：`UserCandidateRanker` 与 [LearningMemory] 用 `attachMemory` 连起来之后的行为。
 *
 * 覆盖四件事：
 * 1. 同一次事件不会在两个层里各记一遍（单次 SELECT 仍等于 1.0）；
 * 2. 删除 / 切走 / 三次划过在两层同时降权；
 * 3. `boost()` 把记忆加分叠加在词频表加分之上（并遵守 `MAX_BOOST` 封顶）；
 * 4. 同一份 `usage.tsv` + `personal.tsv` 被两个实例依次 load 时结果一致（模拟进程重启）。
 */
class LearningMemoryBridgeTest {

    private val wechat = "com.tencent.mm"
    private val browser = "com.android.chrome"
    private val t0 = 1_700_000_000_000L

    /** 同时实现两个 `Storage`，需要落盘时也能直接断言内容。 */
    private class MemStorage(var content: String? = null) :
        UserCandidateRanker.Storage, LearningMemory.Storage {
        override fun read(): String? = content

        override fun write(content: String) {
            this.content = content
        }
    }

    private class Fixture(now: Long) {
        val ranker = UserCandidateRanker(MemStorage(), clock = { now })
        val memory = LearningMemory(clock = { now })
        val pipeline = LearningPipeline(ranker, memory, clock = { now })

        init {
            ranker.attachMemory(memory)
            ranker.setCurrentPackage("com.tencent.mm")
        }
    }

    @Test
    fun singleSelectIsNotCountedTwice() {
        val f = Fixture(t0)
        f.ranker.record("笑", "xs", Kind.SELECT)

        assertEquals(1.0, f.ranker.entries().single().count, 1e-9)
        assertEquals(1.0, f.memory.layers(wechat, "笑", t0).packageLayer, 1e-9)
    }

    @Test
    fun pipelineDoesNotDoubleWriteWhenRankerMirrors() {
        val f = Fixture(t0)
        f.pipeline.onEvent(
            LearningEvent(LearningSignal.SELECTED, "笑", pkg = wechat, code = "xs", timestampMs = t0),
        )

        assertEquals(1.0, f.ranker.entries().single().count, 1e-9)
        assertEquals(1.0, f.memory.layers(wechat, "笑", t0).packageLayer, 1e-9)
    }

    @Test
    fun committedIsWeakerThanSelectedOnBothSides() {
        val f = Fixture(t0)
        f.ranker.record("选", "xs", Kind.SELECT)
        f.ranker.record("选", "xs", Kind.AUTO_COMMIT)

        assertEquals(1.5, f.ranker.entries().single().count, 1e-9)
        assertEquals(1.5, f.memory.layers(wechat, "选", t0).packageLayer, 1e-9)
    }

    @Test
    fun deletedAfterCommitDropsBothLayers() {
        val f = Fixture(t0)
        repeat(3) { f.ranker.record("笑", "xs", Kind.SELECT) }
        assertEquals(3.0, f.ranker.entries().single().count, 1e-9)
        assertEquals(3.0, f.memory.layers(wechat, "笑", t0).packageLayer, 1e-9)

        f.ranker.noteDeletedAfterCommit("笑", "xs")

        assertEquals(1.5, f.ranker.entries().single().count, 1e-9)
        assertEquals(1.5, f.memory.layers(wechat, "笑", t0).packageLayer, 1e-9)
    }

    @Test
    fun switchAwayDropsBothLayersAndClearsSession() {
        val f = Fixture(t0)
        repeat(2) { f.ranker.record("笑", "xs", Kind.SELECT) }
        assertTrue(f.memory.layers(wechat, "笑", t0).session > 0.0)

        f.ranker.noteSwitched("笑", "xs")

        assertEquals(1.0, f.ranker.entries().single().count, 1e-9)
        assertEquals(1.0, f.memory.layers(wechat, "笑", t0).packageLayer, 1e-9)
        assertEquals(0.0, f.memory.layers(wechat, "笑", t0).session, 1e-9)
    }

    @Test
    fun threePassOversPenalizeBothLayers() {
        val f = Fixture(t0)
        f.ranker.record("笑", "xs", Kind.SELECT)
        repeat(3) { f.ranker.notePassedOver("笑", "xs") }

        assertEquals(0.5, f.ranker.entries().single().count, 1e-9)
        assertEquals(0.5, f.memory.layers(wechat, "笑", t0).packageLayer, 1e-9)
    }

    @Test
    fun memoryBoostIsAddedOnTopOfRankerBoost() {
        val plain = UserCandidateRanker(MemStorage(), clock = { t0 })
        val bridged = UserCandidateRanker(MemStorage(), clock = { t0 })
        val memory = LearningMemory(clock = { t0 })
        bridged.attachMemory(memory)
        bridged.setCurrentPackage(wechat)

        plain.record("笑", "xs", Kind.SELECT)
        bridged.record("笑", "xs", Kind.SELECT)

        val base = plain.boost("笑", "xs", t0)
        val extra = memory.boost(wechat, "笑", t0)
        assertTrue(extra > 0.0)
        val expected = minOf(UserCandidateRanker.MAX_BOOST, base + extra)
        assertEquals(expected, bridged.boost("笑", "xs", t0), 1e-9)
        assertTrue(bridged.boost("笑", "xs", t0) > base)
    }

    @Test
    fun reorderSeesMemoryOnlyWords() {
        val f = Fixture(t0)
        // 只在记忆层里有信号、词频表里没有：重排仍然要把它抬起来。
        f.memory.record(wechat, "你", t0, 3.0)
        // 触发一次懒加载：首帧 reorder 为了不阻塞按键会直接返回原序。
        f.ranker.entries()

        val reordered = f.ranker.reorder(listOf("好", "你"), "xs")
        assertEquals(listOf("你", "好"), reordered)
    }

    @Test
    fun memoryBucketFollowsCurrentPackage() {
        val f = Fixture(t0)
        f.ranker.setCurrentPackage(wechat)
        f.ranker.record("笑", "xs", Kind.SELECT)
        f.ranker.setCurrentPackage(browser)
        f.ranker.record("笑", "xs", Kind.SELECT)

        assertEquals(1.0, f.memory.layers(wechat, "笑", t0).packageLayer, 1e-9)
        assertEquals(1.0, f.memory.layers(browser, "笑", t0).packageLayer, 1e-9)
        // 长期层跨包求和，所以两个桶加起来是 2.0。
        assertEquals(2.0, f.memory.layers(wechat, "笑", t0).longTerm, 1e-9)
    }

    @Test
    fun explicitPackageOverridesCurrentBucket() {
        val f = Fixture(t0)
        f.ranker.setCurrentPackage(wechat)
        f.ranker.record("笑", "xs", Kind.SELECT, pkg = browser)

        assertEquals(1.0, f.memory.layers(browser, "笑", t0).packageLayer, 1e-9)
        assertEquals(0.0, f.memory.layers(wechat, "笑", t0).packageLayer, 0.0)
    }

    @Test
    fun memoryAndRankerSurviveTwoLoadsFromDisk() {
        val dir = Files.createTempDirectory("learning-bridge").toFile()
        try {
            val usageFile = File(dir, "usage.tsv")
            val personalFile = File(dir, "personal.tsv")

            val ranker1 = UserCandidateRanker(UserCandidateRanker.FileStorage(usageFile), clock = { t0 })
            val memory1 = LearningMemory(testFileStorage(personalFile), clock = { t0 })
            ranker1.attachMemory(memory1)
            ranker1.setCurrentPackage(wechat)
            repeat(2) { ranker1.record("笑", "xs", Kind.SELECT) }
            ranker1.record("哈", "xs", Kind.AUTO_COMMIT)
            ranker1.noteDeletedAfterCommit("哈", "xs")
            ranker1.flush()
            memory1.flush()

            // 第二次 load：全新实例、同一批文件（等价于进程重启）。
            val ranker2 = UserCandidateRanker(UserCandidateRanker.FileStorage(usageFile), clock = { t0 })
            val memory2 = LearningMemory(testFileStorage(personalFile), clock = { t0 })
            ranker2.attachMemory(memory2)
            ranker2.setCurrentPackage(wechat)

            val entries = ranker2.entries().associateBy { it.word }
            assertEquals(2.0, entries.getValue("笑").count, 1e-9)
            // 0.5（自动上屏）− 1.5（上屏即删）≤ 0，行被删掉。
            assertNull(entries["哈"])
            assertEquals(2.0, memory2.layers(wechat, "笑", t0).packageLayer, 1e-9)

            // 再 load 一次，boost 必须完全一致（读盘是确定性的）。
            val ranker3 = UserCandidateRanker(UserCandidateRanker.FileStorage(usageFile), clock = { t0 })
            val memory3 = LearningMemory(testFileStorage(personalFile), clock = { t0 })
            ranker3.attachMemory(memory3)
            ranker3.setCurrentPackage(wechat)
            assertEquals(ranker2.boost("笑", "xs", t0), ranker3.boost("笑", "xs", t0), 1e-9)
            assertTrue(ranker2.boost("笑", "xs", t0) > 0.0)
        } finally {
            dir.deleteRecursively()
        }
    }
}
