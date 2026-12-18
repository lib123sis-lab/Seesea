package org.fcitx.fcitx5.android.data.ranking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 三.4：四类信号统一成 [LearningEvent] 后，同时落到词频表和三层的记忆。
 */
class LearningEventTest {

    private val now = 1_700_000_000_000L
    private val wechat = "com.tencent.mm"

    private class MemoryStorage : UserCandidateRanker.Storage {
        var content: String? = null
        override fun read(): String? = content
        override fun write(content: String) {
            this.content = content
        }
    }

    private class Fixture {
        val ranker = UserCandidateRanker(MemoryStorage(), clock = { 1_700_000_000_000L })
        val memory = LearningMemory(clock = { 1_700_000_000_000L })
        val pipeline = LearningPipeline(ranker, memory, clock = { 1_700_000_000_000L })
    }

    private fun event(
        signal: LearningSignal,
        word: String,
        code: String? = "xs",
        pkg: String = "com.tencent.mm",
    ) = LearningEvent(signal = signal, word = word, pkg = pkg, code = code, timestampMs = 1_700_000_000_000L)

    @Test
    fun selectedFeedsBothStores() {
        val f = Fixture()
        f.pipeline.onEvent(event(LearningSignal.SELECTED, "笑"))

        assertEquals(1.0, f.ranker.entries().single().count, 1e-9)
        assertEquals(1.0, f.memory.layers(wechat, "笑", now).packageLayer, 1e-9)
        assertTrue(f.pipeline.query.boost(wechat, "笑", now) > 0.0)
    }

    @Test
    fun committedIsWeakerThanSelected() {
        val f = Fixture()
        f.pipeline.onEvent(event(LearningSignal.SELECTED, "选"))
        f.pipeline.onEvent(event(LearningSignal.COMMITTED, "选"))

        assertEquals(1.5, f.ranker.entries().single().count, 1e-9)
        assertEquals(1.5, f.memory.layers(wechat, "选", now).packageLayer, 1e-9)
    }

    @Test
    fun passedOverThreeTimesDemotesInBothStores() {
        val f = Fixture()
        repeat(3) { f.pipeline.onEvent(event(LearningSignal.SELECTED, "笑")) }
        repeat(3) { f.pipeline.onEvent(event(LearningSignal.PASSED_OVER, "笑")) }

        assertEquals(1.5, f.ranker.entries().single().count, 1e-9)
        assertEquals(2.5, f.memory.layers(wechat, "笑", now).packageLayer, 1e-9)
    }

    @Test
    fun deletedEventRemovesThePositiveWeight() {
        val f = Fixture()
        f.pipeline.onEvent(event(LearningSignal.SELECTED, "笑"))
        f.pipeline.onEvent(event(LearningSignal.DELETED, "笑"))

        assertTrue(f.ranker.entries().isEmpty())
        assertTrue(f.memory.rows().isEmpty())
    }

    @Test
    fun eventWithoutCodeOnlyTouchesMemory() {
        val f = Fixture()
        f.pipeline.onEvent(event(LearningSignal.SELECTED, "笑", code = null))

        assertTrue(f.ranker.entries().isEmpty())
        assertEquals(1.0, f.memory.layers(wechat, "笑", now).packageLayer, 1e-9)
    }

    @Test
    fun eventsAreBucketByPackage() {
        val f = Fixture()
        f.pipeline.onEvent(event(LearningSignal.SELECTED, "笑"))
        f.pipeline.onEvent(event(LearningSignal.SELECTED, "搜", pkg = "com.android.chrome"))

        assertEquals(0.0, f.memory.layers("com.android.chrome", "笑", now).packageLayer, 0.0)
        assertEquals(0.0, f.memory.layers(wechat, "搜", now).packageLayer, 0.0)
    }

    @Test
    fun switchAwayClearsSessionAndPunishesVisibleWords() {
        val f = Fixture()
        f.pipeline.onEvent(event(LearningSignal.SELECTED, "笑"))
        repeat(3) { f.ranker.record("好", "hao", UserCandidateRanker.Kind.SELECT) }
        assertEquals(1.0, f.memory.layers(wechat, "笑", now).session, 1e-9)
        assertEquals(3.0, f.ranker.entries().first { it.word == "好" }.count, 1e-9)

        f.pipeline.onSwitchAway(wechat, "hao", listOf("好"))

        assertEquals(0.0, f.memory.layers(wechat, "笑", now).session, 0.0)
        assertEquals(2.0, f.ranker.entries().first { it.word == "好" }.count, 1e-9)
    }

    @Test
    fun querySourceExposesTopWords() {
        val f = Fixture()
        repeat(2) { f.pipeline.onEvent(event(LearningSignal.SELECTED, "笑")) }
        f.pipeline.onEvent(event(LearningSignal.SELECTED, "好"))

        assertEquals(listOf("笑", "好"), f.pipeline.query.topWords(wechat, 10))
    }
}
