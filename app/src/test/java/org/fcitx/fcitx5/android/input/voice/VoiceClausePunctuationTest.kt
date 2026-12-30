// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceClausePunctuationTest {
    private fun checkSentence(expected: String) {
        val source = expected.filterNot { it in "，。？“”" }
        val actual = VoiceRulePunctuator.finish("cn", source)
        assertEquals(source, expected, actual)
        assertEquals(source, actual.filterNot { it in "，。？“”" })
        assertEquals(actual, VoiceRulePunctuator.finish("cn", actual))
    }

    @Test fun separatesIndependentSubjectsAndArrangements() {
        checkSentence("周六送东西的是我哥，我姐要去上课。")
        checkSentence("楼下正在施工，你先去前台等一会儿。")
        checkSentence("刚才楼里没有网络，您最后说的那部分我没听到。")
        checkSentence("培训调到周四下午三点半，地点不变。")
        checkSentence("我去学校接她，公司那边小陈负责。")
        checkSentence("那件蓝色的外套啊，是我朋友送的，就先留着吧。")
    }

    @Test fun questionsAndDeliberateEmphasis() {
        checkSentence("慢点，慢点，你先听我把话说完。")
        checkSentence("你收到邮件了吗？我这边还没看到回复。")
        checkSentence("请问投影仪能用吗？我这台PC显示Error 403。")
        checkSentence("谁能告诉我，从这里到最近的医院要多久？")
        checkSentence("有没有人知道，去图书馆怎么走？")
    }

    @Test fun retainsTheScopeOfConditionsAndNegatives() {
        checkSentence("如果没有收到邮件，也不代表申请没通过，你先检查一下记录。")
        checkSentence("要是天气再变冷，就记得多穿衣服。")
        checkSentence("他原话是“我不同意这次调动”，你别把那个“不”字漏了。")
        assertEquals("为什么“你好”要写两次？", VoiceRulePunctuator.finish("cn", "为什么“你好”要写两次"))
        assertEquals("他说“你有没有空”之后就走了。", VoiceRulePunctuator.finish("cn", "他说“你有没有空”之后就走了"))
    }

    @Test fun narrativeCanContainSeveralSentences() {
        checkSentence("上午我们去上课的时候，老师说整体不错，就是发音有点问题。" +
            "她帮我改好了，说明天要是还有疑问，就再去找她。所以我们先练习一遍，行吗？")
    }

    @Test fun neverGuessQuotedContentOrNumbers() {
        for (text in listOf(
            "我爸我妈都要去上班。", "开会日期是周五下午三点半到五点。", "我在等你在楼下拍的照片。",
            "这就是你最后说的那句话。", "他帮我介绍了那个说话的人。", "要是明天我们就能出发就好了。",
            "那些不是你的就别拿。", "我把你的那份也一起带回来。", "那台机器的型号是A-12。",
            "我想知道你能去吗这个句子怎么写。", "他原话是我不同意你别把那个没字漏了。",
            "我今天之所以提前出门是怕迟到。", "他说“你有没有空”之后就走了。",
            "那句话里有两个不字。", "她说“下雨的时候你就留下来”，我记得。",
            "订单号0042，金额1,100.50元。", "问号键怎么打？", "你问的是A-12还是A-21？",
            "先别动，等我回来再说。", "他写的是“我不同意但是我会尊重你”。",
            "有没有人知道答案？", "我知道你说的是谁。"
        )) assertEquals(text, text, VoiceRulePunctuator.finish("zh", text))
    }

    @Test fun leavesSpokenCommandsAndEnglishAlone() {
        assertEquals("慢点慢点，你先听我说。", VoiceRulePunctuator.finish("cn", "慢点慢点逗号你先听我说"))
        assertEquals("Can you check WiFi?", VoiceRulePunctuator.finish("en", "Can you check WiFi"))
    }

    @Test fun aPronounCanStillBelongToThePrecedingClause() {
        for (text in listOf(
            "如果你同意我就请大家先出发。",
            "如果他今天晚上早点下班我们就直接过去。",
            "主要是速度太慢就再去找他。",
            "他昨天没答应也不代表他希望你先开口。",
            "我在维护你在学校的名声。",
            "你等你学校那边小陈去签字吧。",
            "我说的是我爸我妈要一起出发。",
            "这家店的老板让他帮我买好了说明书明天发给我。"
        )) checkSentence(text)
        checkSentence("如果下班后还有时间，就先帮我问一下能不能去银行吗？")
    }
}
