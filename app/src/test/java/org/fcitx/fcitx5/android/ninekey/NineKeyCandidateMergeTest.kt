/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateBudget
import org.fcitx.fcitx5.android.input.candidates.NineKeyRanking
import org.junit.Assert.assertEquals
import org.junit.Test

/** 清单 9：跨来源去重时合并分数（EXACT 2.0 / PREFIX 1.0 相加后封顶 2.5）。 */
class NineKeyCandidateMergeTest {

    @Test
    fun threeSourcesMergeIntoOneCandidateWithCappedScore() {
        val collector = NineKeyCandidateBudget.Collector()
        collector.offer("不要", 1.0, NineKeyRanking.Source.EXACT)
        collector.offer("不要", 1.0, NineKeyRanking.Source.PREFIX)
        collector.offer("不要", 1.0, NineKeyRanking.Source.ABBREV)

        assertEquals(listOf("不要"), collector.ranked())
        assertEquals(2.5, collector.scoreOf("不要")!!, 1e-9)
        assertEquals(
            setOf(
                NineKeyRanking.Source.EXACT,
                NineKeyRanking.Source.PREFIX,
                NineKeyRanking.Source.ABBREV,
            ),
            collector.sourcesOf("不要"),
        )
        assertEquals(NineKeyRanking.Source.EXACT, collector.rankedMerged().single().bestSource)
    }

    @Test
    fun sameSourceKeepsBestScoreInsteadOfSumming() {
        val collector = NineKeyCandidateBudget.Collector()
        collector.offer("好", 0.5, NineKeyRanking.Source.PREFIX)
        collector.offer("好", 0.8, NineKeyRanking.Source.PREFIX)
        assertEquals(0.8, collector.scoreOf("好")!!, 1e-9)
    }

    @Test
    fun legacyPlainOfferBehavesAsBefore() {
        val collector = NineKeyCandidateBudget.Collector()
        collector.offer("词", 3.0)
        collector.offer("词", 1.0)
        assertEquals(3.0, collector.scoreOf("词")!!, 1e-9)
        assertEquals(emptySet<NineKeyRanking.Source>(), collector.sourcesOf("词"))
    }

    @Test
    fun mergedScoreOrdersAboveSingleSourceScore() {
        val collector = NineKeyCandidateBudget.Collector()
        collector.offer("甲", 1.0, NineKeyRanking.Source.EXACT)
        collector.offer("乙", 1.0, NineKeyRanking.Source.PREFIX)
        collector.offer("乙", 1.0, NineKeyRanking.Source.ABBREV)

        // 甲 = 2.0，乙 = 1.0 + 0.85 = 1.85。
        assertEquals(listOf("甲", "乙"), collector.ranked())
    }

    @Test
    fun mergedScoreNeverExceedsTheCap() {
        val collector = NineKeyCandidateBudget.Collector()
        collector.offer("暴", 2.0, NineKeyRanking.Source.EXACT)
        collector.offer("暴", 2.0, NineKeyRanking.Source.PREFIX)
        collector.offer("暴", 2.0, NineKeyRanking.Source.ABBREV)
        assertEquals(NineKeyCandidateBudget.MERGED_SCORE_CAP, collector.scoreOf("暴")!!, 1e-9)
    }

    /**
     * T-P2-01「取消 EXACT 分数压平」：两个词都被压到 2.5 时，过去靠先来后到决定先后，
     * 合成分更弱的词只要先进榜就能压住更强的词。排序必须看未封顶的合成分。
     *
     * 甲 = EXACT 1.0 + ABBREV 1.0 = 2.85（先到）；乙 = EXACT 1.0 + PREFIX 1.0 = 3.0（后到）。
     * 两者的展示分都是 2.5，但乙更强，必须排在前面。
     */
    @Test
    fun flattenedTiesAreOrderedByTheirUncappedSum() {
        val collector = NineKeyCandidateBudget.Collector()
        collector.offer("甲", 1.0, NineKeyRanking.Source.EXACT)
        collector.offer("甲", 1.0, NineKeyRanking.Source.ABBREV)
        collector.offer("乙", 1.0, NineKeyRanking.Source.EXACT)
        collector.offer("乙", 1.0, NineKeyRanking.Source.PREFIX)

        assertEquals(listOf("乙", "甲"), collector.ranked())
        val merged = collector.rankedMerged().associateBy { it.word }
        assertEquals(NineKeyCandidateBudget.MERGED_SCORE_CAP, merged.getValue("甲").score, 1e-9)
        assertEquals(NineKeyCandidateBudget.MERGED_SCORE_CAP, merged.getValue("乙").score, 1e-9)
    }
}
