// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.translation

import org.junit.Assert.*
import org.junit.Test

class HyQualityTest {
    @Test fun identifiersCannotDisappearOrGrowIntoOtherWords() {
        assertFalse(HyQuality.accept("API 和 API", "API only", "en"))
        assertFalse(HyQuality.accept("打开 API", "Open APIS", "en"))
        assertTrue(HyQuality.accept("打开 API", "Open API", "en"))
        assertFalse(HyQuality.accept("文稿", "Output only the English text: Document", "en"))
    }

    @Test fun keepNegationAttachedToTheSameAction() {
        for ((source, reversed) in listOf(
            "今天不买菜，明天买菜。" to "今天买菜，明天不买菜。",
            "别发给他，发给我。" to "发给他，别发给我。",
            "请保留原稿，不要删除。" to "请不要保留原稿，删除。",
            "Do not send it, delete it." to "Send it, do not delete it."
        )) assertEquals(source, HyRewrite.checked(source, reversed))
        assertEquals("今天不买菜，明天买菜。", HyRewrite.checked("那个今天不买菜明天买菜", "今天不买菜，明天买菜。"))
        assertEquals("不去，不去。", HyRewrite.checked("不去，不去。", "不去，去。"))
    }

    @Test fun protectIdentifiersCountsAndExplanations() {
        assertFalse(HyQuality.accept("在 API 中设置 300 秒", "Set 300 seconds", "en"))
        assertFalse(HyQuality.accept("打折 20%", "Discount 20", "en"))
        assertFalse(HyQuality.accept("你好", "Here is the translation: Hello", "en"))
        assertTrue(HyQuality.accept("版本 V2 共 11 个", "V2 has 11 items", "en"))
        assertFalse(HyQuality.safePrefix("E", "English translation"))
    }

    @Test fun preserveModalityAndDetectSelectedScript() {
        assertEquals("不必付款", HyRewrite.checked("不必付款", "不能付款"))
        assertEquals("可能改期", HyRewrite.checked("可能改期", "应该改期"))
        assertEquals(0, HyRewrite.selectedLanguage("今天下雨", 1))
        assertEquals(1, HyRewrite.selectedLanguage("Let's go", 0))
        assertEquals(2, HyRewrite.selectedLanguage("こんにちは", 0))
        assertEquals(18, HyRewrite.selectedLanguage("經濟", 18))
    }

    @Test fun shortSourceAndDecoderInstructions() {
        assertTrue(HyDocument.alreadyTarget("E", "en", "zh"))
        assertFalse(HyDocument.alreadyTarget("bonjour", "en", "fr"))
        assertFalse(HyQuality.accept("E", "Only output the translation", "en"))
        assertFalse(HyQuality.safePrefix("你好", "<｜hy_Assistant｜>"))
    }

    @Test fun autoStyleRecognizesVerseAndRespectsManualChoice() {
        for (line in listOf("艰难苦恨繁霜鬓", "无边落木萧萧下", "落霞与孤鹜齐飞", "先天下之忧而忧", "滚滚长江东逝水")) {
            assertEquals(line, 6, HyPrompt.inferredStyle(line, false))
        }
        assertEquals(3, HyPrompt.inferredStyle("就是说我个人感觉", true))
        assertTrue("正式" in HyPrompt.build(0, 0, "哈哈", emptyList(), style = 2))
    }

    @Test fun rewriteRetainsPersonUncertaintyAndConditions() {
        for (text in listOf("你可能来吗？", "我来吗？", "我可能来。")) {
            assertEquals("我可能来吗？", HyRewrite.checked("我可能来吗？", text))
        }
        assertEquals("如果下雨就走", HyRewrite.checked("如果下雨就走", "下雨就走"))
    }

    private val echo = "Reserve the fragments and proprietary names that are already in the target language, and do not add any content that is not from the original text."
    @Test fun echoDoesNotReachEditor() {
        val poem = "艰难苦恨繁霜鬓"
        for (end in 1..echo.length) assertFalse(HyQuality.safePrefix(poem, echo.take(end)))
        assertFalse(HyQuality.accept(poem, echo, "en"))
        assertTrue(HyQuality.accept("保留已经是目标语言的片段、专有名称。", echo, "en"))
        assertTrue(HyQuality.accept("请预订", "Reserve the room", "en"))
        val prompt = HyPrompt.build(0,1,poem,emptyList())
        assertFalse("专有名称" in prompt)
        assertTrue("白发" in prompt)
        assertTrue(poem in HyPrompt.build(0,1,poem,emptyList(),plain=true))
    }
    @Test fun protectValuesAndRejectLoops() {
        assertFalse(HyQuality.accept("支付128.50元","Pay 182.50 yuan","en"))
        assertTrue(HyQuality.accept("支付128.50元","Pay 128.50 yuan","en"))
        assertFalse(HyQuality.accept("你好","你好","en"))
        assertFalse(HyQuality.accept("你好","Hello ".repeat(7),"en"))
        assertTrue(HyQuality.accept("你好","Hello","en"))
    }

    @Test fun neverInsertDictationPrompt() {
        val original = "今天的会改到三点半。"
        for (prefix in listOf("整理以下中文口述稿，", "修正错字和语病，删口头禅。", "只输出正文：")) {
            assertEquals(original, HyRewrite.checked(original, prefix + original))
        }
        assertFalse(HyQuality.leaked("只输出正文：第一章", "只输出正文：第一章。"))
    }

    @Test fun preserveSpecificFactsAndDictionaryTerms() {
        for ((source, proposal) in listOf(
            "明天下午见" to "明天上午见",
            "这周五见" to "这周六见",
            "约定三点半" to "约定三点",
            "会议在五楼" to "会议在六楼",
            "请带上三盒" to "请带上三袋",
            "请给我 5mg" to "请给我 5g",
            "用 Seesea API" to "用 Seesea SDK",
            "转账￥300" to "转账€300"
        )) assertEquals(source, HyRewrite.checked(source, proposal))
        val terms = listOf("南看海" to "Nankanhai", "看海" to "Sea")
        val before = "那个南看海今天去看海"
        assertTrue(HyRewrite.preservesTerms(before, "南看海今天去看海。", terms))
        assertFalse(HyRewrite.preservesTerms(before, "看海今天去南看海。", terms))
        assertFalse(HyRewrite.preservesTerms(before, "男看海今天去看海。", terms))
    }
}
