// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.*
import org.junit.Test

class ReadingIntentTest {
    @Test fun initialsRespectRegisterAndBothLiveAlternatives() {
        fun choose(code: String, context: String?, other: String = "蚌埠住了") =
            ReadingContext.initialLeader(code, "绷不住了", other, context)
        assertEquals("蚌埠住了", choose("bbzl", null))
        assertEquals("绷不住了", choose("bbzl", "我实在bbzl"))
        assertEquals("蚌埠住了", choose("bbzl", "哈哈"))
        assertEquals("绷不住了", choose("bbzl", null, "不变质量"))
        assertEquals("绷不住了", choose("bengbuzhule", null))
        assertEquals("绷不住了", choose("2295", null))
        assertEquals("经济业务", ReadingContext.initialLeader("jjyw", "津津有味", "经济业务", "这笔"))
        assertEquals("津津有味", ReadingContext.initialLeader("jjyw", "津津有味", "经济业务", "看得"))
    }

    @Test fun earlyChoiceAgreesWithFinalAndRespectsLearnedAlternate() {
        val pair = listOf("绷不住了", "蚌埠住了")
        assertEquals(pair.reversed(), ReadingContext.orderedPair("bbzl", pair, null, null))
        assertEquals(pair, ReadingContext.orderedPair("bbzl", pair, "哈哈", "绷不住了"))
        assertEquals(pair, ReadingContext.orderedPair("bbzl", pair, "实在", null))
        assertTrue(ReadingContext.allowEarlyParticle("nsni", "行，"))
        assertFalse(ReadingContext.allowEarlyParticle("nsni", "希望nsni"))
        assertFalse(ReadingContext.allowEarlyParticle("nsni", "增强"))
        assertTrue(ReadingContext.allowEarlyParticle("nswo", "希望"))
    }

    @Test fun intactPronounBeatsFuzzySplitUnlessContextSupportsIt() {
        for ((code, word) in listOf("nsni" to "那你", "nswo" to "那我", "nsta" to "那他")) {
            assertEquals(word, ExactPhrasePromotion.neighborParticle(code))
            assertTrue(ReadingContext.preferNeighbor("能顺利", word, null))
            assertFalse(ReadingContext.preferNeighbor("能顺利", word, "希望"))
            assertFalse(ReadingContext.preferNeighbor("耐受力", word, "增强"))
            assertFalse(ReadingContext.preferNeighbor("ASCII", word, null))
            assertFalse(ReadingContext.preferNeighbor(word, word, null))
        }
        assertNull(ExactPhrasePromotion.neighborParticle("nani"))
    }
}
