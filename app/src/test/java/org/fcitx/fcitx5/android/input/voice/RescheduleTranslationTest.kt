// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class RescheduleTranslationTest {
    @Test fun compareEachSentenceInsteadOfHidingAChangeBehindAnotherSentence() {
        for ((a,b) in listOf(
            "钥匙在桌上。出门记得带上。" to "关键就在桌上。出门记得带它。",
            "我到家了。你在哪里？" to "我在家。你在哪里？",
            "昨天下雨了。今天阳光很好。" to "昨天下雨了。今天天气很好。",
            "今天天气很好。明天再看吧。" to "今天天气很好。明天见。",
            "我们走吧。再想想吧。" to "我们走。再想想吧。",
            "先别发。你先看看。" to "先发送。你先别看。",
            "我买了。你收到了吗？" to "我买了吗？你收到了。"
        )) assertEquals(a, true, SpokenChinese.needsReview(a,b))
        for ((a,b) in listOf(
            "先别发。" to "先不要发送。",
            "请先别转发。" to "请先不要转发。",
            "钥匙放在桌上。" to "钥匙在桌子上。",
            "我到家了。" to "我已经回到家了。"
        )) assertEquals(a, false, SpokenChinese.needsReview(a,b))
        for (b in listOf("先发送。","先不用发。","先不要转发。","先不要发给他。","先不要发货。"))
            assertEquals(b, true, SpokenChinese.needsReview("先别发。",b))
    }

    @Test fun polishOnlyIndividuallyAlignedStatements() {
        assertEquals("我们出发吧。我已处理完毕。", SpokenChinese.backTranslation(
            "我们出发吧。我已经处理好了。", "我们出发。我已经完成了它。"))
        for (b in listOf("我们出发。", "我们出发。你准备好了。", "我们出发！你准备好了吗？"))
            assertEquals(b, b, SpokenChinese.backTranslation("我们出发吧。你准备好了吗？", b))
        assertEquals("我们出发。请保留原文。", SpokenChinese.backTranslation(
            "我们出发吧。请保留原文。", "我们出发。请保留原文。"))
    }

    @Test fun restoresOnlyTheMissingFinalParticleAndFlagsOtherToneOrOrderChanges() {
        for (action in listOf("我们出发", "周末去图书馆", "下周一起讨论", "还是再想想", "你先别发")) {
            assertEquals(action + "吧。", SpokenChinese.backTranslation(action + "吧。", action + "。"))
            assertEquals(action + "吧", SpokenChinese.backTranslation(action + "吧", action))
        }
        for ((source, changed) in listOf(
            "下周一起讨论吧。" to "今天一起讨论。",
            "你先别发吧。" to "你先发。",
            "我们一起出发吧。" to "他们一起出发。",
            "先检查附件，再回复客户。" to "回复客户。"
        )) {
            assertEquals(changed, SpokenChinese.backTranslation(source, changed))
            assertEquals(true, SpokenChinese.omittedDetail(source, changed))
        }
        assertEquals(false, SpokenChinese.omittedDetail("去酒吧。", "去酒馆。"))
        assertEquals(false, SpokenChinese.omittedDetail("改天去吧。", "不如改天去。"))
        assertEquals("走。", SpokenChinese.backTranslation("走吧？", "走。"))
        assertEquals("请保留原话。", SpokenChinese.backTranslation("请保留原话吧。", "请保留原话。"))
        assertEquals("你是否能够确认地址吗？",
            SpokenChinese.backTranslation("您能否确认地址？", "你是否能够确认地址吗？"))
        assertEquals("您是否能够确认地址吗？",
            SpokenChinese.backTranslation("您可以不要确认地址吗？", "您是否能够确认地址吗？"))
    }

    @Test fun punctuationKeepsConditionsAndSuggestionsAttachedToTheirSubjects() {
        assertEquals("我建议大家先核对名单。", SpokenChinese.suggest("我有个建议，就是大家先核对名单。", true))
        assertEquals("我们建议暂时别发。", SpokenChinese.suggest("我们的建议呢，就是暂时别发。", true))
        for (text in listOf("如果明天还下雨，我们就改坐地铁吧。", "要是时间允许，大家就一起讨论吧。",
                "如果地铁晚点，你就先回去。", "如果他同意我们就去。")) {
            val raw = text.filterNot { it in "，。" }
            assertEquals(text, VoiceRulePunctuator.finish("cn", raw))
            assertEquals(text, VoiceRulePunctuator.finish("cn", text))
        }
    }

    @Test fun flagLossesWithoutReplacingTheUserVisibleTranslation() {
        fun check(source: String, result: String, expected: Boolean) {
            assertEquals(result, expected, SpokenChinese.omittedDetail(source, result))
            assertEquals(result, SpokenChinese.backTranslation(source, result))
        }
        val mail = "这份材料要等经理签字后才能寄出。"
        check(mail, "经理签字后才能发送。", true)
        check(mail, "这份材料经经理签字后寄出。", true)
        check(mail, "这份材料须等经理签字后才能寄出。", false)
        check("那份报告要邮寄给老师。", "那份报告要发给老师。", true)
        check("如果明天还下雨，我们就改坐地铁。", "如果明天下雨，我们就改乘地铁。", true)
        check("如果还在下雪，别出去。", "如果仍然下雪，别出去。", false)
        check("请把发票发给她。", "请将发票发给她。", false)
    }

    @Test fun restoresOnlyAnElidedObjectWithUnchangedDestination() {
        assertEquals("请将会议改到明天下午。", SpokenChinese.backTranslation("请把会议改到明天下午。", "请改到明天下午。"))
        assertEquals("麻烦您将A3面试调到周五上午。", SpokenChinese.backTranslation("麻烦您把A3面试调整到周五上午。", "调到周五上午。"))
    }

    @Test fun neverSplicesAcrossNegationTimeChangesOrAnExistingObject() {
        for ((source, result) in listOf(
            "不要把会议改到明天。" to "请改到明天。",
            "请把会议改到明天。" to "请改到后天。",
            "请把会议改到明天。" to "请将会面调到明天。",
            "请把会议改到明天，午饭照常。" to "改到明天。",
            "请把会议改到明天。" to "请改到明天吗？"
        )) assertEquals(result, SpokenChinese.backTranslation(source, result))
    }
}
