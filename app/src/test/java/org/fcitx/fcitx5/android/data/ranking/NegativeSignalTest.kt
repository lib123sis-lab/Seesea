package org.fcitx.fcitx5.android.data.ranking

import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 二.3 负样本三信号：上屏后删除、切走输入法/键盘、以及原有的“划过”累计。
 */
class NegativeSignalTest {

    private val now = 1_000L

    private class MemoryStorage : UserCandidateRanker.Storage {
        var content: String? = null
        override fun read(): String? = content
        override fun write(content: String) {
            this.content = content
        }
    }

    private fun ranker(
        deletedAfterCommitWeight: Double = UserCandidateRanker.DELETE_AFTER_COMMIT_WEIGHT,
        switchedWeight: Double = UserCandidateRanker.SWITCHED_WEIGHT,
    ): UserCandidateRanker = UserCandidateRanker(
        MemoryStorage(),
        clock = { now },
        deletedAfterCommitWeight = deletedAfterCommitWeight,
        switchedWeight = switchedWeight,
    )

    @Test
    fun deletedAfterCommitDemotesTheSameWord() {
        val ranker = ranker()
        repeat(3) { ranker.record("笑", "xs", Kind.SELECT) }
        val before = ranker.boost("笑", "xs", now)
        assertTrue(before > 0.0)

        ranker.noteDeletedAfterCommit("笑", "xs")
        assertEquals(1.5, ranker.entries().single().count, 1e-9)
        assertTrue(
            "上屏后删除必须让同词下次排得更后",
            ranker.boost("笑", "xs", now) < before,
        )

        // 再删一次扣到 0 以下，整行移除，下次回到引擎默认顺序。
        ranker.noteDeletedAfterCommit("笑", "xs")
        assertTrue(ranker.entries().isEmpty())
        assertEquals(0.0, ranker.boost("笑", "xs", now), 0.0)
    }

    @Test
    fun switchingAwayDemotes() {
        val ranker = ranker()
        repeat(3) { ranker.record("笑", "xs", Kind.SELECT) }
        val before = ranker.boost("笑", "xs", now)

        ranker.noteSwitched("笑", "xs")
        assertEquals(2.0, ranker.entries().single().count, 1e-9)
        assertTrue(ranker.boost("笑", "xs", now) < before)
    }

    @Test
    fun passedOverAccumulatesThenHalves() {
        val ranker = ranker()
        repeat(3) { ranker.record("笑", "xs", Kind.SELECT) }

        ranker.notePassedOver("笑", "xs")
        ranker.notePassedOver("笑", "xs")
        assertEquals("两次划过还不该扣", 3.0, ranker.entries().single().count, 1e-9)

        ranker.notePassedOver("笑", "xs")
        assertEquals("第三次划过掉一半", 1.5, ranker.entries().single().count, 1e-9)

        // 选中之后计数清零，再划两次也不扣。
        ranker.noteSelected("笑", "xs")
        ranker.notePassedOver("笑", "xs")
        ranker.notePassedOver("笑", "xs")
        assertEquals(1.5, ranker.entries().single().count, 1e-9)
    }

    @Test
    fun deletingResetsThePassOverStreak() {
        val ranker = ranker()
        repeat(3) { ranker.record("笑", "xs", Kind.SELECT) }
        ranker.notePassedOver("笑", "xs")
        ranker.notePassedOver("笑", "xs")

        ranker.noteDeletedAfterCommit("笑", "xs")
        assertEquals(1.5, ranker.entries().single().count, 1e-9)

        // 之前攒的两次划过被清掉，再划两次不应该立刻触发降权。
        ranker.notePassedOver("笑", "xs")
        ranker.notePassedOver("笑", "xs")
        assertEquals(1.5, ranker.entries().single().count, 1e-9)
    }

    @Test
    fun weightsAreConfigurable() {
        val ranker = ranker(deletedAfterCommitWeight = 0.5, switchedWeight = 0.25)
        repeat(3) { ranker.record("笑", "xs", Kind.SELECT) }

        ranker.noteDeletedAfterCommit("笑", "xs")
        assertEquals(2.5, ranker.entries().single().count, 1e-9)

        ranker.noteSwitched("笑", "xs")
        assertEquals(2.25, ranker.entries().single().count, 1e-9)
    }

    @Test
    fun penaltyOnUnknownWordIsANoOp() {
        val ranker = ranker()
        ranker.noteDeletedAfterCommit("笑", "xs")
        ranker.noteSwitched("笑", "xs")
        ranker.notePassedOver("笑", "xs")
        assertTrue(ranker.entries().isEmpty())
    }

    @Test
    fun penaltySurvivesRoundTripAndIsNotResurrected() {
        val storage = MemoryStorage()
        val ranker = UserCandidateRanker(storage, clock = { now })
        repeat(3) { ranker.record("笑", "xs", Kind.SELECT) }
        ranker.noteDeletedAfterCommit("笑", "xs")
        ranker.flush()

        val reloaded = UserCandidateRanker(storage, clock = { now })
        assertEquals(1.5, reloaded.entries().single().count, 1e-9)
    }
}
