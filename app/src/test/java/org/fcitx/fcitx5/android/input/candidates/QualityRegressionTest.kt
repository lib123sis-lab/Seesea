// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.input.candidates.expanded.ExpandedDedup
import org.fcitx.fcitx5.android.input.candidates.horizontal.ContextOffers
import org.fcitx.fcitx5.android.input.candidates.horizontal.ReadingPresentation
import org.fcitx.fcitx5.android.input.keyboard.NineKeySideReading
import org.junit.Assert.*
import org.junit.Test

class QualityRegressionTest {
    @Test fun arbitrarySyllablesMayBeAbbreviatedOnBothLayouts() {
        val db = CommonReadings.build(sequenceOf("浙江大学\tzhe jiang da xue", "浙江大学\tzhe jiang da xue"))
        for (key in listOf("zjiangdxue", "zhedax", "zhejiangdxue", "zjiangdx")) {
            for (query in listOf(key, NineKeyCandidateRules.encodeDigits(key))) {
                val result = db.lookup(query, false).abbreviated
                assertEquals(query, if (key == "zhedax") emptyList<String>() else listOf("浙江大学"), result)
            }
        }
    }

    @Test fun wholeReadingEditsRespectCorrectionsAndPins() {
        val db = CommonReadings.build(sequenceOf("北京\tbei jing", "杭州\thang zhou",
            "满意\tman yi", "背景\tbei jing"))
        for ((key, expected) in mapOf("beijng" to "北京", "hangzhuo" to "杭州", "mannyi" to "满意")) {
            val hit = db.lookup(key, true)
            assertEquals(key, expected, hit.correction)
            assertNull(db.lookup(key, false).correction)
            assertNull(hit.excluding(setOf(expected)).correction)
            val words = listOf("原词", key, "好")
            fun render(pin: Boolean) = ReadingPresentation.merge(hit, words,
                words.withIndex().associate { it.value to it.index }, intArrayOf(7,8,9), -115000, pin, false, key)
            assertEquals(expected, render(false).first.first())
            assertTrue(render(false).second.first() < 0)
            assertEquals("原词", render(true).first.first())
            assertEquals(key, render(false).first.last())
        }
        assertNull(db.lookup("beijing", true).correction)
    }

    @Test fun lockSurvivesAppendAndBackspaceButRejectsOtherReadings() {
        val start = NineKeySideReading("64", listOf("ni"), 0, "ni")
        val lock = requireNotNull(start.resized("64426"))
        assertEquals("426", lock.remaining)
        assertEquals(listOf("你好", "你喊"), lock.completions(listOf(
            "你好" to "ni'hao", "你喊" to "ni han", "你还" to "ni hai",
            "拟稿" to "ni gao", "迷航" to "mi hang"), setOf("拟稿")))
        assertEquals(start, lock.resized("64"))
        assertNull(lock.resized("6"))
        assertNull(lock.resized("64429"))
    }

    @Test fun keepOneShortcutPerKindAndPreserveOriginalTickets() {
        val words = listOf("🌏","🌍","🌎","10:44","10时44分","十时四十四分","时间","事件")
        val result = ExpandedDedup.balance(words.withIndex().toList()) { it.value }
        assertEquals(listOf(0,3,6,7,1,2,4,5), result.map { it.index })
    }

    @Test fun punctuationIsContextualAndBrandsAreOptional() {
        assertEquals("?", ContextOffers.next(requireNotNull(ContextOffers.phrase("Hello how are you")), emptyList()).first())
        assertEquals("are", ContextOffers.next("you", emptyList()).first())
        assertFalse("?" in ContextOffers.next("you", emptyList()))
        assertEquals("NVIDIA", EnglishNames.canonical("nvidia"))
        assertEquals("CPU", EnglishNames.canonical("cpu"))
        assertNull(EnglishNames.canonical("ai"))
    }
}
