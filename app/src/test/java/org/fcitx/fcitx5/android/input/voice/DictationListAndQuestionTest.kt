// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class DictationListAndQuestionTest {
    @Test fun preserveOrdinalWordingInOriginalAndOfferNumberedRowsAsAnEdit() {
        for ((heading, items) in listOf(
            "待办事项如下" to listOf("确认金额", "留好收据"),
            "我有2个要求" to listOf("别放花生", "配料单独装"),
            "出门记３件事" to listOf("关窗", "锁门", "带上门卡"),
            "清单" to listOf("核对A-17", "查验编号032", "确认实际金额", "签字")
        )) {
            val words = items.mapIndexed { i, s -> "第" + "一二三四"[i] + s }
            val raw = heading + words.joinToString("")
            val inline = heading + "，" + words.joinToString("；") { it.take(2) + "，" + it.drop(2) } + "。"
            val rows = heading + "：\n" + items.mapIndexed { i, s -> "${i + 1}. $s" }.joinToString("\n")
            assertEquals(raw, inline, VoiceRulePunctuator.finish("cn", raw))
            assertEquals(raw, inline, VoiceRulePunctuator.finish("cn", inline))
            assertEquals(raw, rows, SpeechEditor.draft(raw, true))
            assertEquals(raw, raw, SpeechEditor.draft(raw, false))
        }
    }

    @Test fun ordinalReferencesAreNotInstructions() {
        for (raw in listOf(
            "第一百页第二百页第三百页", "第一章第二章第三章", "第一阶段收集第二阶段测试第三阶段验收",
            "第一行代码第二行代码第三行代码", "第一人称第二人称第三人称", "第一条规定第二条规定第三条规定",
            "第一千份第二千份第三千份", "我有12个要求第一关窗第二断电", "我有０２个要求第一关窗第二断电",
            "我有三件事第一关窗第二断电", "我有2个要求第一关窗第二断电第三停水",
            "待办事项如下第一确认金额第二保留收据", "她说我有两个要求第一关窗第二断电",
            "原话是我有两个要求第一关窗第二断电"
        )) {
            assertEquals(raw, raw, SpeechEditor.draft(raw, true))
            assertEquals(raw, raw + "。", VoiceRulePunctuator.finish("cn", raw))
        }
    }

    @Test fun directPriceQuestionsRetainOriginalWordsAndRespectNegationAndCommands() {
        for ((raw, original) in listOf(
            "我想问一下寄存行李怎么算钱啊" to "我想问一下，寄存行李怎么算钱啊？",
            "呃我想问一下这边停车过夜怎么算钱啊" to "呃我想问一下，这边停车过夜怎么算钱啊？",
            "这里过夜停车怎么收费" to "这里过夜停车怎么收费？",
            "这儿租车怎么计费呀" to "这儿租车怎么计费呀？",
            "机场接送怎么收费" to "机场接送怎么收费？",
            "停车怎么收费句号" to "停车怎么收费。"
        )) assertEquals(raw, original, VoiceRulePunctuator.finish("cn", raw))
        for (raw in listOf(
            "我不知道停车怎么收费", "她问我行李寄存怎么算钱", "还没确定机场接送怎么收费",
            "过夜停车不按小时怎么收费", "合同中明确租车怎么收费", "停车怎么收费他很清楚"
        )) {
            assertEquals(raw, raw + "。", VoiceRulePunctuator.finish("cn", raw))
            assertEquals(raw, raw, SpeechEditor.draft(raw, true))
        }
        assertEquals("请问，机场接送怎么收费？", SpeechEditor.draft("我想问一下机场接送怎么算钱啊", true))
    }

    @Test fun onlyFormatCompleteLists() {
        val pair = "第一别加香菜第二辣椒和醋都单独装"
        assertEquals("我有两个要求：\n1. 别加香菜\n2. 辣椒和醋都单独装",
            SpeechEditor.draft("嗯我有两个要求$pair", true))
        assertEquals("出门记三件事：\n1. 关窗\n2. 拔插头\n3. 添水",
            SpeechEditor.draft("出门记三件事，第一，关窗，第二，拔插头，第三，添水。", true))
        assertEquals("清单：\n1. 关窗\n2. 断电", SpeechEditor.draft("清单第一关窗第二断电", true))
        assertEquals("我有两个要求$pair", SpeechEditor.draft("我有两个要求$pair", false))
    }

    @Test fun rejectIncompleteOrAmbiguousListsWithoutLosingTheOriginal() {
        val pair = "第一关窗第二断电"
        for (source in listOf(
            "我有三个要求$pair", "嗯我有三个要求$pair", "我有两个要求${pair}第三添水",
            "我有十二个要求$pair", "我有二十二个要求$pair", "我有十二个要求如下：$pair",
            "我有三个要求第一关窗第二断电第二添水", "我有三个要求第一关窗第三添水",
            "这不是两个要求$pair", "我不止两个要求$pair", "我有至少两个要求$pair",
            "第二个要求$pair", "排名如下第一名小王第二名小李", "第一名小王第二名小李第三名小张"
        )) {
            assertEquals(source, source, DictationSpans.layout(source))
            assertEquals(source, source, SpeechEditor.draft(source, true))
        }
    }

    @Test fun onlyPolishAnExplicitFeeQuestion() {
        assertEquals("请问，这边停车过夜怎么收费？", SpeechEditor.draft("呃我想问一下这边停车过夜怎么算钱啊", true))
        assertEquals("请问，寄存行李怎么收费？", SpeechEditor.draft("请问，寄存行李怎么算钱呢？", true))
        assertEquals("请问租车怎么收费？", SpeechEditor.draft("请问租车怎么算钱啊", true))
        assertEquals("请问租车怎么收费", SpeechEditor.draft("请问租车怎么算钱啊", false))
        for (source in listOf(
            "请问，停车3.5元之后怎么算钱啊？", "请问，这边不停车怎么算钱啊？",
            "请问，这笔工资怎么算钱啊？", "请问，停车怎么算钱啊，能开票吗？",
            "她说“请问，停车怎么算钱啊？”", "原话是请问，寄存行李怎么算钱呢？"
        )) assertEquals(source, source, SpeechEditor.draft(source, true))
    }

    @Test fun joinOtherwiseOnlyWhenTheSpeakerActuallyPaused() {
        assertEquals("除非医生说可以停，否则就算不疼了也别擅自停药。",
            SpeechEditor.draft("除非医生说可以停，否则，呃，就算不疼了也别擅自停药。", true))
        assertEquals("先确认，否则就别付35元。", SpeechEditor.draft("先确认，否则，嗯，就别付35元。", true))
        for (source in listOf(
            "先确认，否则，就别付35元。", "原话是先确认，否则，嗯，就别付35元。",
            "“先确认，否则，呃，就别付35元。”", "她说先确认，否则，嗯，就别付35元。"
        )) assertEquals(source, source, SpeechEditor.draft(source, true))
    }
}
