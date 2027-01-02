// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.*
import org.junit.Test

class WrittenChineseTest {
    @Test fun undoOnlyTheCorrectedClock() {
        for (who in listOf("请转告老师，","会议改到","通知同学，","请帮我转告他，"))
            for (d in listOf("周二","周五","后天")) {
                val raw = who+"明天下午三点，不对，"+d+"下午三点吧，算了还是"+d+"下午四点，地点不变。"
                assertEquals(raw, who+d+"下午四点，地点不变。", SpeechEditor.draft(raw,true))
            }
    }

    @Test fun declineAmbiguousOrQuotedContent() {
        for (s in listOf("今晚吃什么？","我真的真的很喜欢！","要不周二，也可以周三，我再问问。",
            "原话就是我觉得吧，那个东西还是有点贵。","他问明天上午三点不对四点吗？","你说的那个什么牌子？",
            "不对称的情况很多。","不是不去，我是还没确定能不能去。","温度是零下三度，不对，四度。",
            "明天九点，也许不对，十点。","那个什么都没说的人是谁？","我就是我，不一样的我。"))
            assertEquals(s,s,SpeechEditor.draft(s,true))
    }

    @Test fun improveSpokenStructureWithoutChangingFacts() {
        val a = "就是我觉得吧这个东西它现在最大的问题就是怎么说呢就是它的这个使用起来的成本还是有一点太高了然后我觉得后面可以稍微再优化一下。"
        val b = SpeechEditor.draft(a,true)
        assertTrue(b,"成本偏高" in b && "进一步优化" in b && "就是" !in b && "怎么说" !in b)
        val c = "明天要做的事情有这么几个，一个是交报告，然后还有就是给老师发邮件，还有那个什么，对了，完成PPT。"
        assertEquals("明天要做的事情：\n1. 交报告\n2. 给老师发邮件\n3. 完成PPT",SpeechEditor.draft(c,true))
        assertFalse(SpeechEditor.draft("我就想着算了吧，明天可能再看看。",true).contains("决定"))
        assertFalse(SpeechEditor.draft(c,false).contains('\n'))
    }

    @Test fun keepRolesWhileMovingCompleteClauses() {
        for ((a,b) in listOf(
            "从目前的这些数据上来看，证据还不够充分。" to "从目前的数据看，证据还不够充分。",
            "我想弄清楚的问题就是谁负责审批。" to "我想弄清楚谁负责审批。",
            "研究小组之所以推迟答辩，是因为导师还没回来。" to "因为导师还没回来，所以研究小组推迟答辩。",
            "我们之所以推迟到周三，是因为小刘周二要出差。" to "因为小刘周二要出差，所以我们推迟到周三。",
            "这份报告吧，我就是觉得可能还得再想想。" to "我觉得这份报告可能还需要再考虑一下。",
            "我们可以提交，前提是老师先签字。" to "在老师先签字的前提下，我们可以提交。",
            "我们暂时不发货，原因是因为货款还没到账。" to "因为货款还没到账，所以我们暂时不发货。",
            "我目前担心的一个问题就是数据没有备份。" to "我目前担心数据没有备份。"
        )) assertEquals(a,b,SpeechEditor.draft(a,true))
    }

    @Test fun writtenRegisterAndExplicitScheduleRestarts() {
        for ((source, expected) in listOf(
            "我们周二上午十点集合，哦不对，是周三下午两点，地点不变。" to "我们周三下午两点集合，地点不变。",
            "上周，不对，这周五下午三点之前发给我吧。" to "这周五下午三点之前发给我吧。",
            "我觉得这份报告呢，主要的问题就是说，证据还不够充分。" to "我认为，这份报告的主要问题在于证据还不够充分。",
            "我想说的是，其实这次调查吧，整体来看的话，样本量有点少。" to "我认为，总体来看，这次调查的样本量有点少。",
            "他说“我们周二上午十点集合，不对，是周三下午两点”。" to "他说“我们周二上午十点集合，不对，是周三下午两点”。",
            "我们周二上午十点集合，不对，是周三下午两点吗？" to "我们周二上午十点集合，不对，是周三下午两点吗？"
        )) assertEquals(source, expected, SpeechEditor.draft(source, true))
    }
}
