/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.ranking.SyllableAligner
import org.fcitx.fcitx5.android.input.ninekey.NineKeyQualityGate
import org.junit.Assert.*
import org.junit.Test

class RankingRecallV2Test {
    @Test fun rawInitialsSurviveAnUnrelatedAutomaticSplit() {
        for ((word, initials, digits) in listOf(
            Triple("你好", "nh", "64"), Triple("可不可以", "kbky", "5259"),
            Triple("中国人民", "zgrm", "9476"), Triple("可以吗", "kym", "596"),
        )) {
            assertTrue(word, NineKeyQualityGate.acceptsAbbrevWord(word, 1, "m", initials, digits))
        }
        assertFalse(NineKeyQualityGate.acceptsAbbrevWord("你好", 1, "m", "nh", "65"))
        assertFalse(NineKeyQualityGate.acceptsAbbrevWord("遮山镇快乐", 4, "zskl", "zszkl", "9755"))
        assertFalse(NineKeyQualityGate.acceptsAbbrevWord("好吧", 1, "h", "hb", "42622"))
    }

    @Test fun contextBoostCannotPutFuzzyAmongFirstThree() {
        val candidates = listOf("甲","乙","丙","丁").mapIndexed { i, text ->
            NineKeyRanking.Ranked(text, "744", 10.0 - i * 0.1,
                if (i == 3) NineKeyRanking.Source.FUZZY else NineKeyRanking.Source.EXACT)
        }
        val result = NineKeyRanking.rerankWithContext("前", candidates, listOf("丁"))
        assertEquals(listOf("甲","乙","丙","丁"), result.map { it.word })
    }

    @Test fun finalContextCanReorderExactButCannotPromoteFuzzyOrPrefix() {
        val model = object : org.fcitx.fcitx5.android.data.ranking.ContextScorer.LanguageModel {
            override fun id(word: String) = listOf("前","甲","乙","丙","丁").indexOf(word)
            override fun unigram(id: Int) = 0f
            override fun normalizedBigram(previousId: Int, nextId: Int) = nextId.toFloat()
        }
        val scorer = org.fcitx.fcitx5.android.data.ranking.ContextScorer(model)
        val candidates = listOf("甲","乙","丙","丁").mapIndexed { i, text ->
            NineKeyRanking.Ranked(text, "744", 10.0 - i, when (i) {
                2 -> NineKeyRanking.Source.PREFIX
                3 -> NineKeyRanking.Source.FUZZY
                else -> NineKeyRanking.Source.EXACT
            })
        }
        assertEquals(listOf("乙","甲","丙","丁"), NineKeyRanking.contextualOrder(candidates, scorer, "前"))
    }

    @Test fun shorthandIsBetterThanWrongReadingButDoesNotCountAsFullPinyin() {
        val readings = mapOf('银' to listOf("yin"), '行' to listOf("xing","hang"), '好' to listOf("hao"))
        val source = SyllableAligner.ReadingSource { readings[it] }
        fun score(code: String) = SyllableAligner.rankingPenalty(code, "银行", source)
        assertTrue(score("yh") > score("ym"))
        assertTrue(score("yx") > score("ym"))
        assertTrue(score("yinhang") > score("yh"))
        assertFalse(SyllableAligner.matches("yh", "银行", source))
        assertEquals(SyllableAligner.MISALIGNED, score("yih"), 0.0)
    }
}
