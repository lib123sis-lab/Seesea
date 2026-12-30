// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import org.junit.Assert.*
import org.junit.Test

class DictationPhrasesTest {
    @Test fun parsesIndependentEnglishAndRetainsMeaning() {
        val sentences = listOf(
            "请把面试改至今天上午。" to "请将面试调整至今天上午。",
            "请将电话会议调整到下周三下午！" to "请将电话会议调整至下周三下午！",
            "今天风很大，出门记得带围巾。" to "今天风很大，出门时记得带围巾。",
            "出门记得带护照。" to "出门时记得带护照。",
            "记得带门卡" to "记得带门卡",
            "请问地铁站在哪儿？" to "请问，地铁站在哪里？",
            "请问，洗手间怎么走？" to "请问，去洗手间怎么走？"
        )
        for ((source, expected) in sentences) {
            val english = requireNotNull(DictationPhrases.translate(source, true))
            assertTrue(english.all { it.code < 128 })
            assertEquals(source, expected, DictationPhrases.translate(english, false))
        }
        assertEquals("请将考试调整至后天中午。", DictationPhrases.translate("Please reschedule the exam for noon on the day after tomorrow.", false))
        assertEquals("Please reschedule the interview for this morning.", DictationPhrases.translate("请把面试改至今天上午。", true))
    }

    @Test fun choosesPrepositionsForTheActionAndLeavesAmbiguousNoonTimesToTheModel() {
        assertEquals("Please reschedule the meeting for noon tomorrow.",
            DictationPhrases.translate("请把会议改到明天中午。", true))
        assertEquals("Please help me verify the list at noon tomorrow.",
            DictationPhrases.translate("明天中午请帮我核对清单。", true))
        assertEquals("Please help me check the file at noon on Friday.",
            DictationPhrases.translate("请周五中午帮我检查文件。", true))
        assertEquals("Remember that at noon next Monday you should bring water.",
            DictationPhrases.translate("下周一中午记得带水。", true))
        assertEquals("请将面试调整至周一中午。",
            DictationPhrases.translate("Please reschedule the interview for noon on Monday.", false))
        assertEquals("请今天中午帮我打印合同。",
            DictationPhrases.translate("Please help me print the contract at noon today.", false))
        assertEquals("后天中午记得带雨伞。",
            DictationPhrases.translate("Remember that at noon on the day after tomorrow you should bring an umbrella.", false))
        assertNull(DictationPhrases.translate("请把会议改到明天中午一点半。", true))
        assertNull(DictationPhrases.translate("请将面试调整至周三中午十二点。", true))
        assertNull(DictationPhrases.translate("Please reschedule the meeting for noon tomorrow at one thirty.", false))
        assertNull(DictationPhrases.translate("Please help me verify the list noon tomorrow.", false))
    }

    @Test fun preservesEverySpokenTimeInBothDirections() {
        for (day in listOf("今天", "明天", "后天", "周五", "下周日")) {
            for (period in listOf("上午", "下午", "晚上")) {
                val reminder = "$day${period}记得带钥匙。"
                val translated = requireNotNull(DictationPhrases.translate(reminder, true))
                assertEquals(reminder, DictationPhrases.translate(translated, false))
                for (hour in listOf("一", "两", "三", "十", "十一", "十二")) {
                    for (half in listOf("", "半")) {
                        val time = "$day$period${hour}点$half"
                        val english = requireNotNull(DictationPhrases.translate("请把视频会议改至$time。", true))
                        assertEquals("请将视频会议调整至$time。", DictationPhrases.translate(english, false))
                    }
                }
            }
        }
        for (time in listOf("三点四十", "三点半左右", "三点或四点", "三点（北京时间）")) {
            assertNull(DictationPhrases.translate("请把会议改至明天下午$time。", true))
        }
    }

    @Test fun exchangesSlotsWithoutLosingTheRecipientOrOrder() {
        val samples = listOf(
            "明天请帮我确认一下订单。" to "请明天帮我确认订单。",
            "下周一上午，请帮我确认一下地址。" to "请下周一上午帮我确认地址。",
            "请今天下午帮我打印申请表。" to "请今天下午帮我打印申请表。",
            "请先检查报告，然后将附件发给她。" to "请先检查报告，再将附件发给她。",
            "请把会议纪要发给我们！" to "请将会议纪要发给我们！",
            "请帮我整理文件。" to "请帮我整理文件。",
            "请核对金额。" to "请核对金额。"
        )
        for ((source, goal) in samples) {
            val english = requireNotNull(DictationPhrases.translate(source, true))
            assertEquals(source, goal, DictationPhrases.translate(english, false))
        }
        assertEquals("Please send the file to them.", DictationPhrases.translate("请把文件发给他们。", true))
        for (s in listOf("请先检查报告，别把文件发给她。", "请核对两份合同。", "请把报告发给陈老师。",
            "请帮我打印申请表和发票。", "如果可以，请核对清单。", "请先检查合同，再把附件发给她和他。")) {
            assertNull(s, DictationPhrases.translate(s, true))
        }
    }

    @Test fun approvalAndWeatherKeepObjectsConditionsAndActions() {
        for ((zh, en, back) in listOf(
            Triple("这份材料要等经理签字后才能寄出。", "This set of materials can be mailed only after the manager signs it.", "这份材料须等经理签字后才能寄出。"),
            Triple("那份合同需要等客户确认后才能提交。", "That contract can be submitted only after the client confirms it.", "那份合同须等客户确认后才能提交。"),
            Triple("如果明天还下雨，我们就改坐地铁。", "If it is still raining tomorrow, we will take the subway instead.", "如果明天仍然下雨，我们就改乘地铁。"),
            Triple("如果下周三上午仍下雪，我就改乘火车。", "If it is still snowing next Wednesday morning, I will take the train instead.", "如果下周三上午仍然下雪，我就改乘火车。")
        )) {
            assertEquals(en, DictationPhrases.translate(zh, true))
            assertEquals(back, DictationPhrases.translate(en, false))
            assertEquals(en, DictationPhrases.translate(back, true))
        }
        for (s in listOf("这份合同不用等客户签字后才能寄出。", "那份合同要等客户确认后才能寄给你。",
            "这份材料要等张经理签字后才能寄出。", "如果明天不下雨，我们就改坐地铁。", "如果明天还下雨，我们就不坐地铁。"))
            assertNull(s, DictationPhrases.translate(s, true))
        assertNull(DictationPhrases.translate("This report can be mailed before the manager signs it.", false))
    }

    @Test fun leavesOtherRequestsForTheModel() {
        for (s in listOf("请不要把会议改到明天下午。", "请把会议改到明天下午3点。", "出门记得带护照和签证。",
            "记得带两把伞", "今天很冷，出门别带外套。", "请问杭州东站在哪里？", "请问，出口在哪里？还有多远？",
            "他说“记得带钥匙”。", "明天请帮我确认一下订单是否发货。", "明天请帮我确认一下第三份订单。", "请把李总的会议改到下周二。")) {
            assertNull(s, DictationPhrases.translate(s, true))
        }
        assertNull(DictationPhrases.translate("Remember not to bring water.", false))
    }
}
