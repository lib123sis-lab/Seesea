// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceIntentTest {
    private fun checkSentence(raw: String, expected: String) {
        val final = VoiceRulePunctuator.finish("cn", raw)
        assertEquals(raw, expected, final)
        assertEquals(final, VoiceRulePunctuator.finish("cn", final))
        assertEquals(raw.filterNot { it in "，。？" }, final.filterNot { it in "，。？" })
    }

    @Test fun directRoutesAndChoicesHaveBoundaries() {
        for (expected in listOf(
            "你好，请问去机场怎么走？", "您好，麻烦问一下到展览馆怎么换乘？",
            "去文化广场怎么坐车？", "从这里到火车站怎么走？",
            "你说的是哪一天，周六还是周日？", "您指的是哪一款，蓝色还是灰色？",
            "你问的是A-12还是A-21？", "你想喝茶还是咖啡？", "明天还是后天？",
            "合同还没签，先别发给他。", "名单尚未确认，暂时不要通知大家。",
            "我没说他不来，我说他不一定来。", "我们没有说要取消，我们说的是推迟。"
        )) checkSentence(expected.filterNot { it in "，。？" }, expected)
        checkSentence("你好，请问到南门怎么走", "你好，请问到南门怎么走？")
        checkSentence("哪一天，明天还是后天", "哪一天，明天还是后天？")
        assertEquals("你好请问去车站怎么走。", VoiceRulePunctuator.finish("cn", "你好请问去车站怎么走句号"))
    }

    @Test fun indirectSpeechAndOrdinaryUsesOfStillAreNotQuestions() {
        for (raw in listOf(
            "我不知道去展厅怎么走", "她问我去图书馆怎么走", "他想知道周三还是周四",
            "我不确定你说的是哪天周六还是周日", "请按原话输入你好请问去机场怎么走",
            "他说原话是你要茶还是咖啡", "你好世界", "你说的还是很有道理",
            "明天还是先等通知", "你要是没空还是算了", "你想去北京还是得先订票",
            "无论上午还是下午都行", "他还没说先别走", "我没说他让我说这件事",
            "你好请问候家人", "你喜欢的还是老样子", "你要是来还是多穿点吧",
            "你要的还是这两个", "去问问老师怎么走", "去车站我知道怎么走",
            "他说名单还没确认先别通知大家", "我没说他和我说过这件事"
        )) checkSentence(raw, raw + "。")
    }

    @Test fun onlyCorrectCompleteReschedulesWithAnIdenticalAction() {
        for ((source, expected) in listOf(
            "明天下午开会不对下周四上午开会" to "下周四上午开会",
            "我们周一上午九点集合，口误，周二下午三点集合。" to "我们周二下午三点集合。",
            "今天见面说错了改成明天见面" to "明天见面",
            "麻烦您就是把这份材料转给我" to "麻烦您把这份材料转给我"
        )) {
            assertEquals(source, expected, SpeechEditor.draft(source, true))
            assertEquals(source, true, SpeechEditor.needsChoice(source, expected))
        }
        for (source in listOf(
            "明天下午开会不对下周四开会", "今天下午出发不对明天上午集合",
            "今天九点面试不对后天25:12面试", "4月2号见面不对4月31号见面",
            "她说明天下午开会不对下周四上午开会", "原话是明天见面不对后天见面",
            "可能明天出发不对后天出发", "明天不开会不对后天不开会",
            "明天开会不对后天开会吗", "明天开会不对后天开会不对周四开会",
            "他问我明天开会不对后天开会", "麻烦你就是要把这份材料转给我",
            "麻烦你就是把这份材料别发给我", "下周一面试不对星期二面试"
        )) assertEquals(source, source, SpeechEditor.draft(source, true))
    }

    @Test fun restoreAnArrivalWithinAlignedSentencesOnly() {
        assertEquals("我到家了。你在哪儿？", SpokenChinese.backTranslation("我到家了。你在哪里？", "我在家。你在哪儿？"))
        assertEquals("等我回来再谈。我们刚到机场了！", SpokenChinese.backTranslation(
            "等我回来再说。我们刚到机场了！", "等我回来再谈。我们现在在机场！"))
        assertEquals("她已经抵达会场了", SpokenChinese.backTranslation("她已经抵达会场了", "她在会场"))
        for ((source, result) in listOf(
            "我到家了。" to "我还不在家。", "我还没到家。" to "我在家。",
            "我到家了。" to "你在家。", "我到家了。" to "我在公司。",
            "我到家了？" to "我在家？", "我到家了。" to "我在家吗？",
            "如果我到家了。" to "我在家。", "我到家了。" to "我已经回到家了。",
            "我到家了。你在哪里？" to "我在家。", "我到家了。保留原话。" to "我在家。保留原话。"
        )) assertEquals(source, result, SpokenChinese.backTranslation(source, result))
    }
}
