// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.*
import org.junit.Test

class DictationIntentTest {
    @Test fun flagIncompleteReturnSegmentsAndChangedObjectsEvenWithAnIntactRecipient() {
        assertTrue(SpokenChinese.needsReview("准备37份", "准备37copies"))
        assertTrue(SpokenChinese.needsReview("把灯交给方经理。", "把灯架交给方经理。"))
        assertTrue(SpokenChinese.needsReview("任务安排给方慧文。", "任务安排给方惠文。"))
        assertTrue(SpokenChinese.needsReview("我会去北门，不对，东门。", "我会去北门，不是东门。"))
        assertFalse(SpokenChinese.needsReview("请把灯交给方经理。", "麻烦将灯交给方经理。"))
    }

    @Test fun explicitYearConstrainsTheDayEvenWhenOnlyMonthAndDayAreRepeated() {
        for (year in listOf("2025", "2100", "二〇二六")) {
            val source = "行程定在${year}年2月28日不对是2月29日"
            assertEquals(source, source, SpeechEditor.draft(source, true))
        }
        for (year in listOf("2028", "2000", "二〇二四")) {
            assertEquals("行程定在${year}年2月29日",
                SpeechEditor.draft("行程定在${year}年2月28日不对是2月29日", true))
        }
    }

    @Test fun doNotDiscardTheSignOfAnAmbiguousRepairOrAnswerAQuestion() {
        for (source in listOf(
            "温度零下三度不对是四度", "水位零下5米不对是6米", "标高﹣九米不对是五米",
            "我们付负五元，不对，我们付六元。", "难道通知小江不对通知小任",
            "岂不是发给小冯不对发给小童", "请通知高主管不对通知何主管吗",
            "经理说我这边目前没有办法处理。", "同学问明天不对后天去吗",
            "或许要7月13号不对7月16号才能完工", "大概六箱不对八箱"
        )) {
            assertEquals(source, source, SpeechEditor.draft(source, true))
            assertNull(source, SpeechEditor.proposal(source))
        }
    }

    @Test fun reviewIdentitySpeechActsAndTheScopeOfSignedAmounts() {
        for ((source, translated) in listOf(
            "通知孙医生。" to "通知杨医生。",
            "请联系冯小冬。" to "请联系冯晓东。",
            "先交给小魏，再交给小何。" to "先交给小何，再交给小魏。",
            "这真是你说的“可以”吗？" to "这真是你说的“也许”吗？",
            "她说“绿灯”。" to "她说“红灯”。",
            "难道明天出发吗？" to "明天出发吗？",
            "山上零下五度。" to "山上五度。",
            "水位负三米到四米。" to "水位三米到负四米。",
            "二〇二八年春天出发。" to "二〇二七年春天出发。"
        )) {
            assertTrue(source, SpokenChinese.needsReview(source, translated))
            assertEquals(translated, SpokenChinese.backTranslation(source, translated))
        }
        assertFalse(SpokenChinese.needsReview("请通知吴经理。", "麻烦通知吴经理。"))
        assertFalse(SpokenChinese.needsReview("明早通知小李。", "明早，通知小李。"))
    }
}
