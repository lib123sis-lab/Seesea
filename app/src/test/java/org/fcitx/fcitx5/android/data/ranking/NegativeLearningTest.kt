/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */

package org.fcitx.fcitx5.android.data.ranking

import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker.Kind
import org.fcitx.fcitx5.android.input.candidates.NineKeyLearnedBoost
import org.fcitx.fcitx5.android.input.candidates.NineKeyRanking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * E3：连续跳过的候选降权。
 *
 * 场景：打同一个码，「像」「想」一直在候选条上，用户连续几次点了后面的「向」——前两个词
 * 是「出现过但没被选中」的负样本。规则：跳过 1–2 次不算（噪声），第 3 次起
 * `-0.1 × (skips - 2)`，第 7 次触底 -0.5；与正向 boost 相加后仍 clamp 在 [-0.5, MAX_BOOST]。
 *
 * 这里锁四件事：惩罚曲线；跳过计数与 `usage.tsv` 的 count 互不污染（独立文件 `skips.tsv`）；
 * 写读往返；以及**跳过后首选真的会变**（不只是算出一个数）。
 */
class NegativeLearningTest {

    private class MemoryStorage(var content: String? = null) : UserCandidateRanker.Storage {
        override fun read(): String? = content
        override fun write(content: String) {
            this.content = content
        }
    }

    private var now = 1_000L
    private val usage = MemoryStorage()
    private val skipFile = MemoryStorage()

    private fun ranker() = UserCandidateRanker(
        storage = usage,
        clock = { now },
        skipStorage = skipFile,
    )

    @Test fun coldPassesReadExistingUsageBeforeApplyingCooldown() {
        val initial = ranker()
        repeat(4) { initial.record("行", "xing", Kind.SELECT) }
        initial.flush()
        val cold = ranker()
        repeat(3) { cold.notePassedOver("行", "xing") }
        cold.flush()
        assertEquals(2.0, ranker().entries().single().count, 1e-9)
        repeat(2) { cold.notePassedOver("行", "xing") }
        cold.record("行", "xing", Kind.SELECT)
        cold.notePassedOver("行", "xing")
        assertEquals(3.0, cold.entries().single().count, 1e-9)
    }

    @Test fun oldSkipsExpireButSelectionsRetainCountAndPriority() {
        val ranker = ranker()
        val ready = java.util.concurrent.CountDownLatch(1)
        ranker.preloadForNineKey { ready.countDown() }
        assertTrue(ready.await(5, java.util.concurrent.TimeUnit.SECONDS))
        repeat(10) { ranker.record("星", "xing", Kind.SELECT) }
        repeat(4) { ranker.recordSkip("xing", "行") }
        assertTrue(ranker.skipPenalty("xing", "行") < 0)
        now += 365L * 86_400_000
        assertEquals(listOf("星"), ranker.wordsForCode("xing"))
        assertEquals("星", ranker.repeatedSelection("xing", listOf("星")))
        assertEquals(0.0, ranker.skipPenalty("xing", "行"), 0.0)
        ranker.recordSkip("xing", "行")
        assertEquals(1, ranker.skipCount("xing", "行"))
        ranker.record("星", "xing", Kind.SELECT)
        assertEquals(11.0, ranker.entries().single().count, 1e-9)
        assertEquals("星", ranker.repeatedSelection("xing", listOf("星")))
    }

    @Test fun deletingNewSelectionsStillRemovesThem() {
        val ranker = ranker()
        repeat(3) {
            ranker.record("星", "xing", Kind.SELECT)
            ranker.noteDeletedAfterCommit("星", "xing")
        }
        assertTrue(ranker.wordsForCode("xing").isEmpty())
    }

    @Test
    fun oneOrTwoSkipsCostNothing() {
        val ranker = ranker()
        repeat(2) { ranker.recordSkip("24", "很") }
        assertEquals(0.0, ranker.skipPenalty("24", "很"), 0.0)
        assertEquals(0.0, ranker.skipPenalty("24", "好"), 0.0)
    }

    @Test
    fun theThirdSkipCostsOneStep() {
        val ranker = ranker()
        repeat(3) { ranker.recordSkip("24", "很") }
        assertEquals(3, ranker.skipCount("24", "很"))
        assertEquals(-0.1, ranker.skipPenalty("24", "很"), 1e-9)
    }

    @Test
    fun fiveSkipsCostThreeSteps() {
        val ranker = ranker()
        repeat(5) { ranker.recordSkip("24", "很") }
        assertEquals(-0.3, ranker.skipPenalty("24", "很"), 1e-9)
    }

    @Test
    fun penaltyIsCappedAtHalfAPoint() {
        val ranker = ranker()
        repeat(20) { ranker.recordSkip("24", "很") }
        // 第 7 次即触底，此后不再线性增长。
        assertEquals(-0.5, ranker.skipPenalty("24", "很"), 1e-9)
        assertEquals(UserCandidateRanker.MAX_SKIP_PENALTY, -ranker.skipPenalty("24", "很"), 1e-9)
    }

    @Test
    fun skipDoesNotPolluteTheUsageCount() {
        val ranker = ranker()
        repeat(3) { ranker.record("很", "24", Kind.SELECT) }
        repeat(4) { ranker.recordSkip("24", "很") }
        // 正反馈仍是 3.0：跳过是独立的一维信号，不写进 usage.tsv 的 count。
        assertEquals(3.0, ranker.entries().single().count, 1e-9)
        assertEquals(-0.2, ranker.skipPenalty("24", "很"), 1e-9)
    }

    @Test
    fun selectingTheWordResetsTheStreak() {
        val ranker = ranker()
        repeat(4) { ranker.recordSkip("24", "很") }
        assertEquals(4, ranker.skipCount("24", "很"))

        ranker.record("很", "24", Kind.SELECT)
        assertEquals(0, ranker.skipCount("24", "很"))
        assertEquals(0.0, ranker.skipPenalty("24", "很"), 0.0)

        // 「连续」重新从 0 开始数：再跳两次仍然无惩罚。
        repeat(2) { ranker.recordSkip("24", "很") }
        assertEquals(0.0, ranker.skipPenalty("24", "很"), 0.0)
    }

    @Test
    fun boostPlusPenaltyStaysInsideTheClamp() {
        val ranker = ranker()
        repeat(20) { ranker.record("很", "24", Kind.SELECT) }
        repeat(20) { ranker.recordSkip("24", "很") }

        val combined = ranker.boost("很", "24", now) + ranker.skipPenalty("24", "很")
        assertTrue("上限不能越过 MAX_BOOST：$combined", combined <= UserCandidateRanker.MAX_BOOST)
        assertTrue("下限不能越过 -MAX_SKIP_PENALTY：$combined", combined >= -UserCandidateRanker.MAX_SKIP_PENALTY)
    }

    @Test
    fun skipsSurviveARestart() {
        val first = ranker()
        repeat(4) { first.recordSkip("24", "很") }
        first.flush()
        val text = skipFile.content
        assertTrue("skips.tsv 必须真的写出来：$text", text != null && text.contains("很"))

        // 新实例（模拟重启）从同一个 skips.tsv 读回计数。
        val second = ranker()
        assertEquals(4, second.skipCount("24", "很"))
        assertEquals(-0.2, second.skipPenalty("24", "很"), 1e-9)
        // 未跳过的词保持 0，坏行/缺行不能变成惩罚。
        assertEquals(0.0, second.skipPenalty("24", "好"), 0.0)
    }

    @Test
    fun skipTableEvictsTheLeastSkippedRow() {
        val ranker = ranker()
        // 被跳 6 次的词先占一格，再把表填到恰好满。
        repeat(6) { ranker.recordSkip("24", "底座") }
        repeat(UserCandidateRanker.MAX_SKIP_ROWS - 1) { index ->
            ranker.recordSkip("24", "词$index")
        }
        assertEquals(UserCandidateRanker.MAX_SKIP_ROWS, ranker.skipRowCount())

        // 再塞一行触发淘汰：丢的必须是「跳得最少」的那一行。
        ranker.recordSkip("24", "溢出行")
        assertEquals(UserCandidateRanker.MAX_SKIP_ROWS, ranker.skipRowCount())
        assertEquals(
            "被跳 6 次的词不能因为塞满容量被淘汰",
            6,
            ranker.skipCount("24", "底座"),
        )
        assertEquals("超出容量时先丢只跳过一次的词", 0, ranker.skipCount("24", "词0"))
        assertEquals("新词本身要留下", 1, ranker.skipCount("24", "溢出行"))
    }

    /**
     * 交付证据：跳过之后，候选条的首选真的换人。
     *
     * 走生产同一条路径（`NineKeyLearnedBoost.apply` + `boost + skipPenalty`）：
     * 初始「好」分更高；连续跳过 5 次后「好」被扣 -0.3，「很」反超成首选。
     */
    @Test
    fun skippingChangesTheTopCandidate() {
        val ranker = ranker()
        val ranked = listOf(
            NineKeyRanking.Ranked("好", "24", 1.0, NineKeyRanking.Source.PREFIX),
            NineKeyRanking.Ranked("很", "24", 0.95, NineKeyRanking.Source.PREFIX),
        )
        val boostOf: (String, String) -> Double = { word, code ->
            ranker.boost(word, code) + ranker.skipPenalty(code, word)
        }

        assertEquals("跳过之前，基础分高的「好」是首选", "好", NineKeyLearnedBoost.apply(ranked, "24", boostOf).first().word)

        repeat(5) { ranker.recordSkip("24", "好") }
        val after = NineKeyLearnedBoost.apply(ranked, "24", boostOf)
        assertEquals("跳过 5 次（-0.3）后「很」必须反超", listOf("很", "好"), after.map { it.word })
        assertEquals(1.0 - 0.3, after.first { it.word == "好" }.score, 1e-9)

        // 跳过 7 次触底 -0.5，差距继续扩大而不是继续线性下滑。
        repeat(2) { ranker.recordSkip("24", "好") }
        val floor = NineKeyLearnedBoost.apply(ranked, "24", boostOf)
        assertEquals(0.5, floor.first { it.word == "好" }.score, 1e-9)
    }

    @Test
    fun negativeBoostIsClampedByTheLearnedBoostGate() {
        // 生产回调异常/离群时也不能把候选打到 -0.5 以下。
        val ranked = listOf(
            NineKeyRanking.Ranked("好", "24", 1.0, NineKeyRanking.Source.PREFIX),
            NineKeyRanking.Ranked("很", "24", 0.9, NineKeyRanking.Source.PREFIX),
        )
        val out = NineKeyLearnedBoost.apply(ranked, "24") { _, _ -> -99.0 }
        assertEquals(1.0 - NineKeyLearnedBoost.MAX_PENALTY, out.first { it.word == "好" }.score, 1e-9)
    }
}
