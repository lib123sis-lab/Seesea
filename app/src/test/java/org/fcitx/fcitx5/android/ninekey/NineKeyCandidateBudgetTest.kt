/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateBudget
import org.fcitx.fcitx5.android.input.candidates.NineKeyRanking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #10: cross-source merge keeps one best score per word and a stable order on ties. */
class NineKeyCandidateBudgetTest {

    @Test
    fun duplicateWordKeepsBestScoreAndFirstPosition() {
        val collector = NineKeyCandidateBudget.Collector()
        collector.offer("你好", 1.0)
        collector.offer("沮丧", 2.0)
        collector.offer("你好", 3.0)

        assertEquals(listOf("你好", "沮丧"), collector.ranked())
        assertEquals(3.0, collector.scoreOf("你好")!!, 1e-9)
        assertEquals(2, collector.size)
    }

    @Test
    fun equalScoresKeepOfferOrder() {
        val collector = NineKeyCandidateBudget.Collector()
        collector.offer("两球", 1.5)
        collector.offer("沮丧", 1.5)
        collector.offer("临朐", 1.5)

        assertEquals(listOf("两球", "沮丧", "临朐"), collector.ranked())
    }

    @Test
    fun limitTruncatesAfterRanking() {
        val collector = NineKeyCandidateBudget.Collector(limit = 2)
        collector.offer("a", 1.0)
        collector.offer("b", 5.0)
        collector.offer("c", 3.0)

        assertEquals(listOf("b", "c"), collector.ranked())
    }

    @Test
    fun exactWordsAreNeverDroppedByTheWhitelist() {
        // 一个词从 PREFIX + ABBREV + FUZZY 三处沾边，权重和 2.4 > EXACT 的 2.0，能在预算里
        // 挤掉纯 EXACT 词；而键盘拿这份名单做成员白名单，被挤出的 EXACT 是整条消失。
        val ranked = buildList {
            repeat(3) { i ->
                add(NineKeyRanking.Ranked("多用$i", "43943", 1.0, NineKeyRanking.Source.PREFIX))
                add(NineKeyRanking.Ranked("多用$i", "43943", 1.0, NineKeyRanking.Source.ABBREV))
                add(NineKeyRanking.Ranked("多用$i", "43943", 1.0, NineKeyRanking.Source.FUZZY))
            }
            add(NineKeyRanking.Ranked("精确", "43943", 1.0, NineKeyRanking.Source.EXACT))
        }

        val collector = NineKeyCandidateBudget.Collector(limit = 3)
        ranked.forEach { collector.offer(it.word, it.score, it.source) }
        assertFalse("前提：预算前三确实被多源词占满", collector.ranked().contains("精确"))

        val allowed = NineKeyCandidateBudget.allowedWords(ranked, limit = 3)
        assertTrue("EXACT 候选不能被白名单淘汰", allowed.contains("精确"))
    }

    @Test
    fun mergeRejectsEmptyWordsAndEmptyInput() {
        assertTrue(NineKeyCandidateBudget.merge(emptyList()).isEmpty())
        assertEquals(
            listOf("你好"),
            NineKeyCandidateBudget.merge(listOf("" to 9.0, "你好" to 1.0))
        )
        assertFalse(NineKeyCandidateBudget.Collector().overflowed)
    }
}
