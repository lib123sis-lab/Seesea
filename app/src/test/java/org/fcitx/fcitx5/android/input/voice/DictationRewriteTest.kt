// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DictationRewriteTest {
    @Test fun localStyleDraftsKeepFactsAndHaveDistinctWording() {
        val text = "我觉得请你明天确认一下这个问题。"
        assertEquals(text, DictationRewrite.styled(text, -1))
        for (mode in listOf(2, 4, 5)) {
            val result = DictationRewrite.styled(text, mode)
            assertTrue(result, result != text && "明天" in result)
        }
        assertTrue("我觉得" in DictationRewrite.styled("我认为他会到。", 1))
        assertTrue("缓缓" in DictationRewrite.styled("他慢慢地走来。", 6))
        assertTrue("此时" in DictationRewrite.styled("在这个时候我们出发。", 3))
        assertEquals("原话请你确认", DictationRewrite.styled("原话请你确认", 5))
    }
    @Test fun formalDeliveryKeepsBothRecipientsThroughModelAndDraftChecks() {
        val original = "那个，麻烦你把文件发给王老师，不要发给李老师。"
        val draft = DictationRewrite.clean(original)
        assertEquals("麻烦你把文件发给王老师，不要发给李老师。", draft)
        val formal = "麻烦您将文件转交给王老师，请勿将文件转交给李老师。"
        fun verify(source: String, reply: String, expected: String) {
            val prepared = DictationRewrite.clean(source)
            val checked = org.fcitx.fcitx5.android.data.translation.HyRewrite.checked(prepared, reply)
            assertEquals(expected, checked)
            assertEquals(expected, DictationRewrite.choose(source, prepared, checked))
            assertEquals(expected, DictationRewrite.choose(source, prepared, reply))
            assertTrue(DictationRewrite.safe(source, expected))
        }
        verify(original, formal, formal)
        for (changed in listOf(
            formal.replace("王老师", "陈老师"),
            formal.replace("李老师", "王老师"),
            "麻烦您将文件转交给李老师，请勿将文件转交给王老师。",
            formal.replace("请勿", "请"),
            formal.replace("请勿将文件", "请勿将合同"),
            formal.replace("转交给", "退还给")
        )) verify(original, changed, draft)
        val timed = "请你明天下午三点把两份报告发给小周，不要发给小林。"
        val polished = "请您明天下午三点将两份报告发送给小周，请勿发送给小林。"
        verify(timed, polished, polished)
        verify(timed, polished.replace("三点", "四点"), timed)
        verify(timed, polished.replace("两份", "三份"), timed)
    }

    @Test fun rejectChangedNamesEvenWhenRolesAndTitlesMatch() {
        for ((source, reply) in listOf(
            "请把材料发给陈思远。" to "请把材料发给陈思源。",
            "王明老师明天来。" to "李明老师明天来。",
            "张伟通知李明。" to "李明通知张伟。",
            "请在上海虹桥站等我。" to "请在上海虹桥机场等我。"
        )) assertEquals(source, DictationRewrite.choose(source, source, reply))
        assertEquals("请您发给陈思远。", DictationRewrite.choose("请你发给陈思远。", "请你发给陈思远。", "请您发给陈思远。"))
    }

    @Test fun preserveSpokenFractionsUnitsAndNegatedAction() {
        for ((source, reply) in listOf(
            "下午三点半见。" to "下午三点见。",
            "每次吃两片。" to "每次吃三片。",
            "面积为5平方米。" to "面积为5平方公里。",
            "密码是七。" to "密码是九。",
            "不打印，保存。" to "打印，不保存。",
            "无需确认。" to "需要确认。",
            "不要发给我，发给他。" to "发给我，不要发给他。"
        )) assertEquals(source, DictationRewrite.choose(source, source, reply))
    }

    @Test fun preserveSpokenMagnitudeTemperatureSignAndUnits() {
        for ((source, changed) in listOf(
            "距离三点五公里" to "距离三点六公里",
            "走了五公里" to "走了五米",
            "今天零下十二度" to "今天十二度",
            "温度是零下 12 ℃" to "温度是12℃",
            "用量为3.5毫克" to "用量为3.5克",
            "比例是百分之五" to "比例是百分之六"
        )) assertEquals(source, DictationRewrite.choose(source, source, changed))
        assertTrue(DictationRewrite.safe("距离 3.5 公里。", "距离3.5公里。"))
    }

    @Test fun rejectSwappedRecipientsChangedAddressOrLostQuestion() {
        for ((draft, changed) in listOf(
            "麻烦把资料给小张。" to "麻烦把资料给小李。",
            "请到人民路取件。" to "请到建设路取件。",
            "难道明天就能去吗？" to "明天就能去。",
            "寄到二栋三楼。" to "寄到三栋二楼。"
        )) assertEquals(draft, DictationRewrite.choose(draft, draft, changed))
    }

    @Test fun preserveSenderAndRecipientEvenIfReportAndTimeMatch() {
        val spoken = "我想，我想请你明天上午把报告发给我。"
        val draft = DictationRewrite.clean(spoken)
        assertEquals(draft, DictationRewrite.choose(spoken, draft, "我打算明天上午把报告发给你哦。"))
        val samePeople = "你帮我把文件交给他。"
        assertEquals(samePeople, DictationRewrite.choose(samePeople, samePeople, "你让我把文件交给他。"))
        val formal = "我想请您明天上午把报告发给我。"
        assertEquals(formal, DictationRewrite.choose(spoken, draft, formal))
    }

    @Test fun shortNaturalDraftsSkipInferenceWithoutOverridingOtherStyles() {
        assertFalse(DictationRewrite.shouldRun("明天见。", 0))
        assertFalse(DictationRewrite.shouldRun("请你跟我那个那个说一下这件事。", -1))
        assertTrue(DictationRewrite.shouldRun("请你那个那个说一下。", 0))
        assertTrue(DictationRewrite.shouldRun("明天见。", 2))
    }

    @Test fun keepModalityAndTime() {
        assertFalse(DictationRewrite.safe("我可能明天去", "我明天去"))
        assertFalse(DictationRewrite.safe("我明天下午去", "我明天上午去"))
        assertFalse(DictationRewrite.safe("I might go", "I will go"))
        assertFalse(DictationRewrite.safe("哈哈哈，真的真的好吃", "哈哈，好吃"))
        assertTrue(DictationRewrite.safe("我就是那个明天可能去", "我明天可能去。"))
    }

    @Test fun grammarAndMeaning() {
        assertEquals("通过这次培训，我学会了游泳。", DictationRewrite.clean("通过这次培训，使我学会了游泳。"))
        assertEquals("能不能成功，关键在于我们共同努力。", DictationRewrite.clean("能不能成功的关键在于我们共同努力的结果。"))
        assertEquals("今天晚上你有空给我回个电话。", DictationRewrite.clean("你有空给我回个电话，今天晚上。"))
        val before = "我今天可能下午有事，可能没有办法参加。"
        val after = "今天下午我可能有事，可能没法参加。"
        assertTrue(DictationRewrite.safe(before, after))
        assertEquals(after, org.fcitx.fcitx5.android.data.translation.HyRewrite.checked(before, after))
        assertFalse(DictationRewrite.safe(before, "今天下午我有事，没法参加。"))
        val speech = "就是那个我今天的话可能就是说下午有事情所以说这个会议我可能没有办法参加了。"
        val clearer = "今天下午我可能有点事，所以这次会议我可能没法参加。"
        val quick = DictationRewrite.clean(speech)
        assertTrue(quick.length < speech.length)
        assertEquals(clearer, DictationRewrite.choose(speech, quick, clearer))
        assertFalse(DictationRewrite.shouldRun("周三见不对是周四下午两点", 0))
        assertFalse(DictationRewrite.shouldRun("请转一千二百二百元", 0))
        val dinner = "你晚上想吃什么？我去买菜。"
        assertEquals(dinner, DictationRewrite.choose(dinner, dinner, "你晚上想吃什么？我去做菜。"))
        assertEquals("明天开会的时候记得带上资料", DictationRewrite.clean("明天开会的时候记得带上资料料"))
        assertEquals("慢慢来，看看这个。", DictationRewrite.clean("慢慢来，看看这个。"))
    }

    @Test fun noisyTranscriptsKeepIntent() {
        for (s in listOf("以经验为准。", "请以经济效益为主。", "那个那个文件呢？", "周三，不对，是周四。")) {
            assertEquals(s, DictationRewrite.clean(s))
        }
        val raw = "不是今天天发是明天发发别发发错了"
        assertTrue(DictationRewrite.shouldRun(raw, 0))
        assertEquals("不是今天发是明天发别发错了", DictationRewrite.clean(raw))
        assertFalse(DictationRewrite.needsModel(raw, DictationRewrite.clean(raw), 1))
        assertEquals("去上海虹桥站", DictationRewrite.clean("去上海虹虹桥桥站"))
        assertEquals("如果明天下雨就改天去", DictationRewrite.clean("其实我这边的话就是想跟你说一下如果明天下雨就改天去"))
    }

    @Test fun speechCleanupAndFallback() {
        val cases = mapOf(
            "那个那个你帮我把那个文件发一下。" to "你帮我把那个文件发一下。",
            "我迟到的原因是因为路上堵车了。" to "我迟到，因为路上堵车了。",
            "我以经到楼下了。" to "我已经到楼下了。",
            "我想在确认一下时间。" to "我想再确认一下时间。",
            "我我我刚才在地铁上。" to "我刚才在地铁上。"
        )
        for ((raw, expected) in cases) {
            val draft = DictationRewrite.clean(raw)
            assertEquals(expected, draft)
            assertEquals(draft, DictationRewrite.choose(raw, draft, null))
            assertEquals(draft, DictationRewrite.choose(raw, draft, raw))
            assertEquals(draft, DictationRewrite.choose(raw, draft, "明天改到3点。"))
        }
        for (raw in listOf("我在公司，再等我十分钟。", "那个文件发给我。", "不是今天发，是明天发。",
            "他说的原话是“那个那个”。", "哈哈哈，真的真的太好笑了。", "如果下雨，就别来。")) {
            assertEquals(raw, DictationRewrite.clean(raw))
        }
        assertFalse(DictationRewrite.safe("一杯半糖，一杯无糖。", "两杯无糖。"))
        assertFalse(DictationRewrite.safe("请发PDF。", "请发PPT。"))
    }

    @Test fun hesitantRestartsAndVerboseRequestsKeepConditionsAndAmounts() {
        val cases = mapOf(
            "我想，我想请你明天上午把报告发给我。" to "我想请你明天上午把报告发给我。",
            "如果明天不下雨，嗯，呃，我们先进行一个讨论。" to "如果明天不下雨，我们先讨论一下。",
            "我因该会在下午三点到。" to "我应该会在下午三点到。",
            "麻烦你在发一遍，金额是￥300。" to "麻烦你再发一遍，金额是￥300。",
            "我个人觉得，我们一起进行一个核对。" to "我觉得，我们一起核对一下。"
        )
        for ((source, expected) in cases) {
            assertEquals(expected, DictationRewrite.clean(source))
            assertEquals(expected, DictationRewrite.choose(source, expected, null))
        }
        assertFalse(DictationRewrite.safe("先付￥300，再付￥500。", "先付￥500，再付￥300。"))
        assertFalse(DictationRewrite.safe("这次不要改时间。", "这次改时间。"))
        for (source in listOf("请你在看一遍以后告诉我。", "嗯。", "请你在发言之前核对一下。", "请重复“我想，我想”。",
            "这个原因该怎么解释？", "你说的是嗯嗯还是啊啊？", "我想，你想，我们都想。")) {
            assertEquals(source, DictationRewrite.clean(source))
        }
    }
}
